package com.tiny.platform.examples.mysql.infrastructure;

import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import tools.jackson.databind.ObjectMapper;

/** Node-local acceptance receiver. Cross-host deployment requires TLS and a separately trusted identity. */
public final class ExampleReceiptHttp implements AutoCloseable {
    public record Delivery(String action, long instance, int attempt, Upload upload, String callbackToken) {
        public Delivery(String action, long instance, int attempt, Upload upload) { this(action, instance, attempt, upload, null); }
        @Override public String toString() { return "Delivery[" + action + ",instance=" + instance + ",attempt=" + attempt + "]"; }
    }
    public record Upload(String dataset, String kind, byte[] content, byte[] manifest) {
        @Override public String toString() { return "Upload[redacted]"; }
    }
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService requests = Executors.newFixedThreadPool(2);
    private final java.util.concurrent.ThreadPoolExecutor work = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16));
    private final java.util.concurrent.ScheduledExecutorService callbacks = Executors.newSingleThreadScheduledExecutor();
    public ExampleReceiptHttp(ExampleReceiptStore store, Long tenant, String secret) throws Exception {
        this(store, tenant, secret, null, null);
    }
    public ExampleReceiptHttp(ExampleReceiptStore store, Long tenant, String secret, CallbackCipher cipher,
            com.tiny.platform.infrastructure.scheduling.service.JobResultCallback callback) throws Exception {
        if ((cipher == null) != (callback == null)) throw new IllegalArgumentException("Callback key and receiver required together");
        if (secret == null || secret.length() < 32 || (tenant != null && tenant <= 0)) throw new IllegalArgumentException("Trusted receiver configuration required");
        byte[] credential = secret.getBytes(StandardCharsets.UTF_8);
        ObjectMapper json = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        server.setExecutor(requests);
        server.createContext("/receipt", exchange -> {
            try (exchange) {
                int status = 200; byte[] response = new byte[0];
                try {
                    if (!exchange.getRequestMethod().equals("POST") || !exchange.getRequestURI().toString().equals("/receipt")) status = 404;
                    else {
                        String supplied = exchange.getRequestHeaders().getFirst("X-Example-Credential");
                        if (supplied == null || !MessageDigest.isEqual(credential, supplied.getBytes(StandardCharsets.UTF_8))) throw new SecurityException();
                        byte[] body = exchange.getRequestBody().readNBytes(12 * 1024 * 1024 + 1);
                        if (body.length > 12 * 1024 * 1024) throw new IllegalArgumentException();
                        var upload = json.readValue(body, Upload.class);
                        response = json.writeValueAsBytes(store.receive(new DatasetIdentity(tenant, upload.dataset()), upload.kind(), upload.content(), upload.manifest()));
                    }
                } catch (SecurityException denied) { status = 403; }
                catch (IllegalArgumentException invalid) { status = 400; }
                catch (Exception failed) { status = 503; }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.createContext("/delivery", exchange -> {
            try (exchange) {
                int status = 200; byte[] response = new byte[0];
                try {
                    if (!exchange.getRequestMethod().equals("POST") || !exchange.getRequestURI().toString().equals("/delivery")) status = 404;
                    else {
                        String supplied = exchange.getRequestHeaders().getFirst("X-Example-Credential");
                        if (supplied == null || !MessageDigest.isEqual(credential, supplied.getBytes(StandardCharsets.UTF_8))) throw new SecurityException();
                        byte[] body = exchange.getRequestBody().readNBytes(12 * 1024 * 1024 + 1);
                        if (body.length > 12 * 1024 * 1024) throw new IllegalArgumentException();
                        var request = json.readValue(body, Delivery.class);
                        var observation = switch (request.action()) {
                            case "submit" -> store.accept(tenant, request.instance(), request.attempt(), request.upload(), request.callbackToken(), cipher);
                            case "query" -> store.query(tenant, request.instance(), request.attempt());
                            default -> throw new IllegalArgumentException("Unknown delivery action");
                        };
                        if (observation.phase() == com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.ACCEPTED) {
                            try { work.execute(() -> store.execute(tenant, request.instance(), request.attempt())); }
                            catch (java.util.concurrent.RejectedExecutionException busy) { /* Poll retries admission of durable ACCEPTED work. */ }
                            status = 202;
                        }
                        response = json.writeValueAsBytes(observation);
                    }
                } catch (SecurityException denied) { status = 403; }
                catch (IllegalArgumentException invalid) { status = 400; }
                catch (Exception failed) { status = 503; }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        if (callback != null) callbacks.scheduleWithFixedDelay(() -> {
            java.util.Map<String,Object> event = null;
            boolean acknowledged = false;
            try {
                event = store.claimCallback(tenant);
                if (event == null) return;
                long instance = ((Number) event.get("instance_id")).longValue();
                int attempt = ((Number) event.get("attempt")).intValue();
                String token = cipher.decrypt((String) event.get("token_cipher"), ExampleReceiptStore.callbackIdentity(tenant, (String) event.get("job_key")));
                acknowledged = callback.callback(instance, attempt, tenant, token, store.query(tenant, instance, attempt));
            } catch (Exception unavailable) {
                // Do not expose callback tokens or artifact content. Pending/dead outbox remains queryable.
                if (event != null) System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                        "Delivery callback not acknowledged; eventId={0}", event.get("id"));
            } finally {
                if (event != null) try { store.finishCallback(tenant, ((Number) event.get("id")).longValue(), acknowledged); }
                catch (Exception unavailable) { /* Persistent claim expires; never discard an unacknowledged event. */ }
            }
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);
    }
    public URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/receipt"); }
    public URI deliveryEndpoint() { return endpoint().resolve("/delivery"); }
    @Override public void close() {
        callbacks.shutdown();
        try {
            if (!callbacks.awaitTermination(40, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Delivery callback still active");
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        server.stop(0); requests.shutdown(); work.shutdown();
        try {
            if (!requests.awaitTermination(45, java.util.concurrent.TimeUnit.SECONDS) || !work.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS))
                throw new IllegalStateException("Delivery work still active");
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
    }
}
