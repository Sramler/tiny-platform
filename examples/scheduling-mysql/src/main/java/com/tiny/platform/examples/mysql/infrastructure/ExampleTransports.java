package com.tiny.platform.examples.mysql.infrastructure;

import com.google.protobuf.StringValue;
import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobResultCallback;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import tools.jackson.databind.ObjectMapper;

/** Opt-in node-local service adapters. Never bind to external interfaces or expose anonymous business APIs. */
public final class ExampleTransports implements AutoCloseable {
    public record Request(String action, long instance, int attempt, String dataset, ExampleJobStore.Operation operation,
                          boolean asynchronous, String callbackToken, JobHandler.Mode callbackMode) {
        public Request(String action, long instance, int attempt, String dataset, ExampleJobStore.Operation operation, boolean asynchronous) {
            this(action, instance, attempt, dataset, operation, asynchronous, null, null);
        }
        @Override public String toString() { return "ExampleRequest[" + action + ",instance=" + instance + ",attempt=" + attempt + "]"; }
    }
    private record Envelope(String credential, Request request) {
        @Override public String toString() { return "ExampleEnvelope[redacted]"; }
    }
    private static final MethodDescriptor<StringValue, StringValue> METHOD = MethodDescriptor
            .<StringValue, StringValue>newBuilder().setType(MethodDescriptor.MethodType.UNARY)
            .setFullMethodName("tiny.examples.mysql.Job/Execute")
            .setRequestMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance()))
            .setResponseMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance())).build();
    private final ObjectMapper json = new ObjectMapper();
    private final ExampleJobStore store;
    private final Long tenant;
    private final String credential;
    private final CallbackCipher cipher;
    private final JobResultCallback callback;
    private final ScheduledExecutorService deliveries = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService requests = Executors.newFixedThreadPool(4);
    private final ThreadPoolExecutor work = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), new ThreadPoolExecutor.AbortPolicy());
    private final HttpServer httpServer;
    private final Server grpcServer;
    private final ManagedChannel channel;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public ExampleTransports(ExampleJobStore store, Long tenant, String credential) throws Exception {
        this(store, tenant, credential, null, null);
    }
    public ExampleTransports(ExampleJobStore store, Long tenant, String credential, CallbackCipher cipher, JobResultCallback callback) throws Exception {
        if (credential == null || credential.length() < 32) throw new IllegalArgumentException("Strong service credential required");
        if (tenant != null && tenant <= 0) throw new IllegalArgumentException("Invalid service scope");
        this.store = store;
        this.tenant = tenant;
        this.credential = credential;
        if ((cipher == null) != (callback == null)) throw new IllegalArgumentException("Callback cipher and receiver required together");
        this.cipher = cipher;
        this.callback = callback;
        httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        httpServer.setExecutor(requests);
        httpServer.createContext("/job", exchange -> {
            try (exchange) {
                int status = 200;
                byte[] response = new byte[0];
                try {
                    if (!"POST".equals(exchange.getRequestMethod()) || !"/job".equals(exchange.getRequestURI().toString())) {
                        status = 404;
                    } else {
                        var bytes = exchange.getRequestBody().readNBytes(8193);
                        if (bytes.length > 8192) throw new IllegalArgumentException("Request too large");
                        response = json.writeValueAsBytes(dispatch(json.readValue(bytes, Envelope.class)));
                    }
                } catch (SecurityException denied) { status = 403; }
                catch (IllegalArgumentException invalid) { status = 400; }
                catch (Exception failure) { status = 503; }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        grpcServer = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
                .executor(requests).maxInboundMessageSize(8192)
                .addService(ServerServiceDefinition.builder("tiny.examples.mysql.Job").addMethod(METHOD,
                        ServerCalls.asyncUnaryCall((request, observer) -> {
                            try {
                                observer.onNext(StringValue.of(json.writeValueAsString(dispatch(json.readValue(request.getValue(), Envelope.class)))));
                                observer.onCompleted();
                            } catch (SecurityException denied) { observer.onError(Status.PERMISSION_DENIED.asRuntimeException()); }
                            catch (IllegalArgumentException invalid) { observer.onError(Status.INVALID_ARGUMENT.asRuntimeException()); }
                            catch (Exception failure) { observer.onError(Status.UNAVAILABLE.asRuntimeException()); }
                        })).build()).build().start();
        httpServer.start();
        channel = NettyChannelBuilder.forAddress("127.0.0.1", grpcServer.getPort()).usePlaintext().build();
        if (callback != null) deliveries.scheduleWithFixedDelay(this::deliver, 1, 1, TimeUnit.SECONDS);
    }

    private JobHandler.Observation dispatch(Envelope envelope) {
        if (envelope == null || envelope.credential() == null || !MessageDigest.isEqual(
                credential.getBytes(StandardCharsets.UTF_8), envelope.credential().getBytes(StandardCharsets.UTF_8)))
            throw new SecurityException("Service authentication rejected");
        Request request = java.util.Objects.requireNonNull(envelope.request());
        String key = ExampleJobStore.key(request.instance(), request.attempt());
        if ("callback".equals(request.action())) {
            if (callback == null || request.callbackToken() == null) throw new SecurityException("Callback unavailable");
            var result = store.query(tenant, key);
            if (!result.phase().terminal() || !callback.callback(request.instance(), request.attempt(), tenant, request.callbackToken(), result))
                throw new SecurityException("Callback rejected");
            return result;
        }
        if ("query".equals(request.action())) {
            var state = store.query(tenant, key);
            // Only unclaimed ACCEPTED work may be resumed after admission failure/restart.
            // RUNNING work is never stolen, regardless of age or process liveness guesses.
            if (state.phase() == JobHandler.Phase.ACCEPTED) schedule(key);
            return state;
        }
        if (!"submit".equals(request.action()) || request.operation() == null) throw new IllegalArgumentException("Invalid operation");
        if (request.callbackToken() != null && (callback == null || !request.asynchronous()
                || (request.callbackMode() != JobHandler.Mode.HTTP && request.callbackMode() != JobHandler.Mode.GRPC)))
            throw new IllegalArgumentException("Unsupported callback submission");
        var accepted = store.accept(new DatasetIdentity(tenant, request.dataset()), key, request.operation(), request.callbackToken(),
                request.callbackMode(), request.instance(), request.attempt(), cipher, identity(key));
        if (accepted.phase() != JobHandler.Phase.ACCEPTED) return accepted;
        if (!request.asynchronous()) {
            store.execute(tenant, key);
            return store.query(tenant, key);
        }
        schedule(key);
        return accepted;
    }

    private void schedule(String key) {
        try { work.execute(() -> store.execute(tenant, key)); }
        catch (RejectedExecutionException busy) {
            // Durable acceptance already committed. A later poll retries admission, never reports false failure.
        }
    }

    private String identity(String key) { return (tenant == null ? "PLATFORM" : "TENANT:" + tenant) + ":" + key; }

    private void deliver() {
        Map<String,Object> event = null;
        boolean acknowledged = false;
        try {
            event = store.claimCallback(tenant);
            if (event == null) return;
            long instance = ((Number) event.get("instance_id")).longValue();
            int attempt = ((Number) event.get("attempt")).intValue();
            String token = cipher.decrypt((String) event.get("token_cipher"), identity((String) event.get("job_key")));
            call(JobHandler.Mode.valueOf((String) event.get("transport")),
                    new Request("callback", instance, attempt, null, null, false, token, null), credential);
            acknowledged = true;
        } catch (Exception failure) {
            // No raw request/credential logs. Persistent pending/dead state plus query is the recovery path.
            if (event != null) System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "MySQL example callback not acknowledged; eventId={0}", event.get("id"));
        } finally {
            if (event != null) {
                try { store.finishCallback(tenant, ((Number) event.get("id")).longValue(), acknowledged); }
                catch (Exception unavailable) { /* Lease expires; immutable event can be delivered again. */ }
            }
        }
    }

    public JobHandler.Observation call(JobHandler.Mode mode, Request request, String suppliedCredential) throws Exception {
        String body = json.writeValueAsString(new Envelope(suppliedCredential, request));
        if (mode == JobHandler.Mode.HTTP) {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpServer.getAddress().getPort() + "/job"))
                    .timeout(Duration.ofSeconds(35)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 403) throw new SecurityException("HTTP authentication/scope rejected");
            if (response.statusCode() != 200) throw new IllegalStateException("HTTP example rejected: " + response.statusCode());
            return json.readValue(response.body(), JobHandler.Observation.class);
        }
        if (mode != JobHandler.Mode.GRPC) throw new IllegalArgumentException("Unsupported transport");
        var response = ClientCalls.blockingUnaryCall(channel, METHOD, CallOptions.DEFAULT.withDeadlineAfter(35, TimeUnit.SECONDS), StringValue.of(body));
        return json.readValue(response.getValue(), JobHandler.Observation.class);
    }

    public JobHandler handler(JobHandler.Mode mode, ExampleJobStore.Operation operation, boolean asynchronous) {
        return handler(mode, operation, asynchronous ? JobHandler.ResultMode.POLL : JobHandler.ResultMode.SYNC);
    }
    public JobHandler handler(JobHandler.Mode mode, ExampleJobStore.Operation operation, JobHandler.ResultMode resultMode) {
        if (mode != JobHandler.Mode.HTTP && mode != JobHandler.Mode.GRPC) throw new IllegalArgumentException("Unsupported mode");
        if (resultMode == JobHandler.ResultMode.CALLBACK && callback == null) throw new IllegalStateException("Callback not configured");
        return new JobHandler() {
            public Capabilities capabilities() { return new Capabilities(mode, resultMode, true, false); }
            public Set<String> allowedScopes() { return Set.of(tenant == null ? "PLATFORM" : "TENANT:" + tenant); }
            private void scope(Long value) { if (!java.util.Objects.equals(tenant, value)) throw new SecurityException("Execution scope denied"); }
            public void validate(Invocation invocation, Map<String, Object> params) {
                scope(invocation.context().getExecutionTenantId());
                ExampleParameters.require(params, Set.of("dataset"));
                if (!(params.get("dataset") instanceof String dataset))
                    throw new IllegalArgumentException("Only dataset parameter is accepted");
                new com.tiny.platform.examples.mysql.domain.DatasetIdentity(tenant, dataset);
            }
            public Observation submit(Invocation invocation, Map<String, Object> params) throws Exception {
                validate(invocation, params);
                String dataset = (String) params.get("dataset");
                invocation.log("MySQL 示例提交：" + mode + "/" + operation);
                boolean usesCallback = resultMode == ResultMode.CALLBACK;
                if (usesCallback && (invocation.callbackToken() == null || invocation.callbackToken().isBlank()))
                    throw new IllegalArgumentException("Platform callback token required");
                return call(mode, new Request("submit", invocation.instanceId(), invocation.attempt(), dataset, operation,
                        resultMode != ResultMode.SYNC, usesCallback ? invocation.callbackToken() : null, usesCallback ? mode : null), credential);
            }
            public Observation query(Long instance, int attempt, Long tenantId, String remoteId) throws Exception {
                scope(tenantId);
                if (!ExampleJobStore.key(instance, attempt).equals(remoteId)) throw new SecurityException("Remote identity mismatch");
                return call(mode, new Request("query", instance, attempt, null, null, false), credential);
            }
        };
    }

    @Override public void close() throws Exception {
        deliveries.shutdown();
        if (!deliveries.awaitTermination(40, TimeUnit.SECONDS)) throw new IllegalStateException("Callback delivery still active");
        httpServer.stop(0);
        grpcServer.shutdown();
        work.shutdown();
        requests.shutdown();
        channel.shutdownNow();
        client.close();
        if (!work.awaitTermination(60, TimeUnit.SECONDS)) throw new IllegalStateException("Unconfirmed business work still active");
        grpcServer.awaitTermination(5, TimeUnit.SECONDS);
        requests.awaitTermination(5, TimeUnit.SECONDS);
    }
}
