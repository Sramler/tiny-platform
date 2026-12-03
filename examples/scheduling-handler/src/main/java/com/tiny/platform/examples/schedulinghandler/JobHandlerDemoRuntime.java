package com.tiny.platform.examples.schedulinghandler;

import com.google.protobuf.StringValue;
import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobResultCallback;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Local integration fixture, not a durable production job server. All targets are fixed loopback sockets. */
public final class JobHandlerDemoRuntime implements AutoCloseable {
    private static final MethodDescriptor<StringValue, StringValue> METHOD = MethodDescriptor
            .<StringValue, StringValue>newBuilder().setType(MethodDescriptor.MethodType.UNARY)
            .setFullMethodName("tiny.demo.Job/Execute")
            .setRequestMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance()))
            .setResponseMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance())).build();
    private final ObjectMapper mapper;
    private final JobResultCallback callback;
    private final String secret = UUID.randomUUID().toString() + UUID.randomUUID();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentMap<String, Work> jobs = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final HttpServer server;
    private final Server grpcServer;
    private final ManagedChannel grpc;
    private final Path scriptDirectory;
    private final Path script;

    public JobHandlerDemoRuntime(ObjectMapper mapper, JobResultCallback callback) throws Exception {
        this.mapper = mapper;
        this.callback = callback;
        scriptDirectory = Files.createTempDirectory("tiny-job-handler-demo-");
        script = scriptDirectory.resolve("sum.sh");
        try (var source = Objects.requireNonNull(getClass().getResourceAsStream("/scheduling-demo/sum.sh"))) {
            Files.copy(source, script);
        }
        script.toFile().setReadOnly();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        server.setExecutor(threads);
        server.createContext("/job", exchange -> {
            try (exchange) {
                byte[] response;
                int status;
                if (!"POST".equals(exchange.getRequestMethod())) { status = 405; response = new byte[0]; }
                else {
                    try {
                        byte[] body = exchange.getRequestBody().readNBytes(16385);
                        if (body.length > 16384) throw new IllegalArgumentException("Oversized request");
                        response = mapper.writeValueAsBytes(dispatch(mapper.readValue(body, Map.class)));
                        status = 200;
                    } catch (SecurityException e) { status = 403; response = new byte[0]; }
                    catch (Exception e) { status = 400; response = new byte[0]; }
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        grpcServer = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
                .maxInboundMessageSize(16384).addService(ServerServiceDefinition.builder("tiny.demo.Job")
                .addMethod(METHOD, ServerCalls.asyncUnaryCall((request, observer) -> {
                    try {
                        observer.onNext(StringValue.of(mapper.writeValueAsString(dispatch(mapper.readValue(request.getValue(), Map.class)))));
                        observer.onCompleted();
                    } catch (SecurityException e) { observer.onError(Status.PERMISSION_DENIED.asRuntimeException()); }
                    catch (Exception e) { observer.onError(Status.INVALID_ARGUMENT.asRuntimeException()); }
                })).build()).build().start();
        grpc = NettyChannelBuilder.forAddress("127.0.0.1", grpcServer.getPort()).usePlaintext().build();
    }

    public JobHandler handler(JobHandler.Mode mode, boolean async) {
        return new JobHandler() {
            public Capabilities capabilities() { return new Capabilities(mode, async ? ResultMode.CALLBACK : ResultMode.SYNC, true, true); }
            public Set<String> allowedScopes() { return Set.of("PLATFORM"); }
            public Observation submit(Invocation invocation, Map<String, Object> params) throws Exception {
                invocation.log("示例业务开始，运行模式=" + mode + "，结果方式=" + (async ? "CALLBACK" : "SYNC"));
                if (invocation.context().getExecutionTenantId() != null) throw new SecurityException("Demo is platform-only");
                Map<String, Object> request = new HashMap<>();
                request.put("op", "submit"); request.put("id", invocation.instanceId().toString()); request.put("attempt", invocation.attempt());
                request.put("token", invocation.callbackToken()); request.put("params", params); request.put("async", async);
                request.put("mode", mode.name());
                return call(mode, request);
            }
            public Observation query(Long id, int attempt, Long tenant, String remoteId) throws Exception {
                if (tenant != null) throw new SecurityException("Demo is platform-only");
                return call(mode, Map.of("op", "query", "id", id.toString(), "attempt", attempt));
            }
            public Observation cancel(Long id, int attempt, Long tenant, String remoteId) throws Exception {
                if (tenant != null) throw new SecurityException("Demo is platform-only");
                return call(mode, Map.of("op", "cancel", "id", id.toString(), "attempt", attempt));
            }
        };
    }

    private JobHandler.Observation call(JobHandler.Mode mode, Map<String, Object> request) throws Exception {
        var envelope = new HashMap<>(request); envelope.put("secret", secret);
        if (mode == JobHandler.Mode.HTTP) {
            var response = http.send(HttpRequest.newBuilder(httpUri()).timeout(Duration.ofSeconds(25))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(envelope))).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("Demo HTTP rejected");
            return mapper.readValue(response.body(), JobHandler.Observation.class);
        }
        if (mode == JobHandler.Mode.GRPC) {
            var response = ClientCalls.blockingUnaryCall(grpc, METHOD, CallOptions.DEFAULT.withDeadlineAfter(25, TimeUnit.SECONDS),
                    StringValue.of(mapper.writeValueAsString(envelope)));
            return mapper.readValue(response.getValue(), JobHandler.Observation.class);
        }
        return dispatch(envelope);
    }

    @SuppressWarnings("unchecked")
    private JobHandler.Observation dispatch(Map<String, Object> request) throws Exception {
        if (!MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8), String.valueOf(request.get("secret")).getBytes(StandardCharsets.UTF_8)))
            throw new SecurityException("Invalid demo service credential");
        long id = Long.parseLong(String.valueOf(request.get("id")));
        int attempt = ((Number) request.get("attempt")).intValue();
        String key = id + ":" + attempt;
        String op = (String) request.get("op");
        if ("callback".equals(op)) {
            var observation = mapper.convertValue(request.get("observation"), JobHandler.Observation.class);
            boolean accepted = callback.callback(id, attempt, null, (String) request.get("token"), observation);
            if (!accepted) throw new SecurityException("Result callback rejected");
            System.getLogger(getClass().getName()).log(System.Logger.Level.INFO,
                    "DEMO_CALLBACK_ACCEPTED instanceId={0}, attempt={1}", id, attempt);
            return observation;
        }
        if (!"submit".equals(op)) {
            Work work = jobs.get(key);
            if (work == null) return new JobHandler.Observation(JobHandler.Phase.UNKNOWN, key, null, "DEMO_STATE_MISSING");
            if ("cancel".equals(op)) work.cancelRequested = true;
            else if (!"query".equals(op)) throw new IllegalArgumentException("Unknown operation");
            return work.observation; // Cancellation request alone is not a termination confirmation.
        }
        Map<String, Object> params = (Map<String, Object>) request.get("params");
        int left = integer(params, "left", 7, -100000, 100000);
        int right = integer(params, "right", 5, -100000, 100000);
        int delay = integer(params, "delayMs", 2000, 0, 10000);
        boolean fail = Boolean.TRUE.equals(params.get("fail"));
        var mode = JobHandler.Mode.valueOf((String) request.get("mode"));
        var work = new Work(key);
        synchronized (jobs) {
            if (jobs.containsKey(key)) return jobs.get(key).observation;
            if (jobs.size() >= 128) jobs.entrySet().removeIf(e -> e.getValue().observation.phase().terminal());
            if (jobs.size() >= 128) throw new IllegalStateException("Demo capacity exceeded");
            jobs.put(key, work);
        }
        boolean async = Boolean.TRUE.equals(request.get("async"));
        Runnable execute = () -> {
            work.observation = new JobHandler.Observation(JobHandler.Phase.RUNNING, key, null, null);
            try {
                Thread.sleep(delay);
                int sum = mode == JobHandler.Mode.SHELL ? shell(left, right) : left + right;
                work.observation = work.cancelRequested ? new JobHandler.Observation(JobHandler.Phase.CANCELLED, key, null, "DEMO_CANCELLED")
                        : fail ? new JobHandler.Observation(JobHandler.Phase.FAILED, key, null, "DEMO_REQUESTED_FAILURE")
                        : new JobHandler.Observation(JobHandler.Phase.SUCCESS, key, Map.of("sum", sum, "mode", mode.name(), "transport", mode == JobHandler.Mode.GRPC ? "grpc-protobuf-loopback" : mode == JobHandler.Mode.HTTP ? "http-loopback" : mode == JobHandler.Mode.SHELL ? "whitelist-process" : "java", "attempt", attempt), null);
            } catch (Exception e) {
                work.observation = new JobHandler.Observation(JobHandler.Phase.FAILED, key, null, "DEMO_EXECUTION_FAILED");
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            }
            if (async) {
                try {
                    call(mode, Map.of("op", "callback", "id", Long.toString(id), "attempt", attempt, "token", request.get("token"), "observation", work.observation));
                } catch (Exception e) {
                    // Query is the bounded recovery path. Never log callback credentials or raw response bodies.
                }
            }
        };
        if (async) { threads.submit(execute); return JobHandler.Observation.accepted(key); }
        execute.run();
        return work.observation;
    }

    static int integer(Map<String, Object> params, String field, int fallback, int min, int max) {
        Object value = params.getOrDefault(field, fallback);
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue() || number.intValue() < min || number.intValue() > max)
            throw new IllegalArgumentException("Invalid demo parameter: " + field);
        return number.intValue();
    }

    private int shell(int left, int right) throws Exception {
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", script.toString());
        builder.environment().clear();
        builder.environment().put("DEMO_LEFT", String.valueOf(left));
        builder.environment().put("DEMO_RIGHT", String.valueOf(right));
        Process process = builder.start();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) throw new IllegalStateException("Script timeout");
            if (process.exitValue() != 0) throw new IllegalStateException("Script failed");
            return Integer.parseInt(new String(process.getInputStream().readNBytes(32), StandardCharsets.UTF_8).trim());
        } finally {
            if (process.isAlive()) { process.destroyForcibly(); process.waitFor(); }
        }
    }

    URI httpUri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/job"); }
    @Override public void close() throws Exception {
        threads.shutdown();
        if (!threads.awaitTermination(30, TimeUnit.SECONDS)) throw new IllegalStateException("Demo work still active");
        server.stop(0); grpc.shutdownNow(); grpcServer.shutdownNow();
        http.close();
        Files.deleteIfExists(script); Files.deleteIfExists(scriptDirectory);
    }
    private static final class Work {
        volatile boolean cancelRequested;
        volatile JobHandler.Observation observation;
        Work(String key) { observation = JobHandler.Observation.accepted(key); }
    }
}
