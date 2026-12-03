package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.util.Map;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Actual SSH artifact/HTTP submission with a controlled in-process platform callback SPI receiver. */
final class DeliveryCallbackChecks {
    static void verify(DataSource source, SshExportHandler ssh, DatasetIdentity scope, Map<String,Object> parameters) throws Exception {
        byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
        var cipher = new CallbackCipher(java.util.Base64.getEncoder().encodeToString(key));
        String secret = java.util.UUID.randomUUID().toString();
        String token = java.util.UUID.randomUUID().toString();
        var calls = new AtomicInteger();
        var accepting = new AtomicBoolean(false);
        var effects = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        var jdbc = new JdbcTemplate(source);
        JobResultCallback callback = (id, attempt, tenant, supplied, result) -> {
            if (id != 302 || attempt != 1 || tenant != null || !token.equals(supplied)
                    || result.phase() != JobHandler.Phase.SUCCESS || !ExampleReceiptStore.jobKey(302,1).equals(result.remoteId())) return false;
            calls.incrementAndGet();
            if (!accepting.get()) return false;
            effects.add(id + ":" + attempt);
            return true;
        };
        var invocation = new JobHandler.Invocation(302L, 1, SchedulingExecutionContext.builder().build(), token);
        String eventKey = ExampleReceiptStore.jobKey(302,1);
        try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret, cipher, callback)) {
            var handler = new HttpDeliveryHandler(receiver.deliveryEndpoint(), secret, null, ssh, JobHandler.ResultMode.CALLBACK);
            require(handler.submit(invocation, parameters).phase() == JobHandler.Phase.ACCEPTED, "Callback not accepted");
            await(() -> calls.get() >= 1);
            require(handler.query(302L,1,null,eventKey).phase() == JobHandler.Phase.SUCCESS, "Query fallback lost committed result");
            try { new ExampleStore(source).cleanup(scope); throw new AssertionError("Pending callback cleanup allowed"); }
            catch (IllegalStateException expected) { }
            try {
                handler.submit(new JobHandler.Invocation(302L,1,SchedulingExecutionContext.builder().build(),"wrong"), parameters);
                throw new AssertionError("Callback credential rebound");
            } catch (java.io.IOException expected) { require(expected.getMessage().endsWith("400"), "Unexpected callback rejection"); }
            String encrypted = jdbc.queryForObject("SELECT token_cipher FROM example_callback_outbox WHERE tenant_id IS NULL AND event_key=?", String.class, eventKey);
            require(!encrypted.contains(token), "Callback credential stored in plaintext");
        }
        // Wait until the failed event is due before proving the other callback dispatcher cannot claim it.
        await(() -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT next_attempt_at<=CURRENT_TIMESTAMP FROM example_callback_outbox WHERE tenant_id IS NULL AND event_key=?", Boolean.class, eventKey)));
        require(new ExampleJobStore(source).claimCallback(null) == null, "Original dispatcher claimed delivery event");
        accepting.set(true);
        try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret, cipher, callback)) {
            await(() -> "ACKNOWLEDGED".equals(jdbc.queryForObject("SELECT state FROM example_callback_outbox WHERE tenant_id IS NULL AND event_key=?", String.class, eventKey)));
            var handler = new HttpDeliveryHandler(receiver.deliveryEndpoint(), secret, null, ssh, JobHandler.ResultMode.CALLBACK);
            var terminal = handler.query(302L,1,null,eventKey);
            require(terminal.equals(handler.submit(invocation, parameters)), "Duplicate callback submit changed result");
            require(callback.callback(302L,1,null,token,terminal) && effects.size()==1 && calls.get()>=2, "Duplicate callback was not idempotent");
            require(!callback.callback(302L,1,null,"wrong",terminal), "Wrong callback credential accepted");
        }
        System.out.println("PASS H02 HTTP/CALLBACK: real SSH artifact, encrypted outbox, rejection/restart redelivery, query fallback, dispatcher isolation, binding/duplicate checks (controlled SPI receiver)");
    }
    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) throw new AssertionError("Delivery callback timeout");
            Thread.sleep(100);
        }
    }
    private static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }
}
