package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real transport/outbox probe with a controlled callback receiver, not scheduler state-machine E2E. */
public final class ExampleCallbackProbe {
    public static void main(String[] args) throws Exception {
        var source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        var business = new ExampleStore(source);
        byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
        var cipher = new CallbackCipher(java.util.Base64.getEncoder().encodeToString(key));
        String secret = java.util.UUID.randomUUID().toString();
        for (var mode : java.util.List.of(JobHandler.Mode.HTTP, JobHandler.Mode.GRPC)) {
            var scope = new DatasetIdentity(null, mode == JobHandler.Mode.HTTP ? "e2e_unload_44332211" : "e2e_unload_55443322");
            long instance = mode == JobHandler.Mode.HTTP ? 100 : 101;
            String token = java.util.UUID.randomUUID().toString();
            var calls = new AtomicInteger();
            var accepting = new java.util.concurrent.atomic.AtomicBoolean(false);
            var effects = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
            JobResultCallback receiver = (id, attempt, tenant, supplied, result) -> {
                if (id != instance || attempt != 1 || tenant != null || !token.equals(supplied) || !result.phase().terminal()) return false;
                calls.incrementAndGet();
                if (!accepting.get()) return false;
                effects.add(id + ":" + attempt);
                return true;
            };
            business.seed(scope);
            try {
                business.prepare(scope); business.increment(scope);
                try (var runtime = new ExampleTransports(new ExampleJobStore(source), null, secret, cipher, receiver)) {
                    var handler = runtime.handler(mode, ExampleJobStore.Operation.FULL, JobHandler.ResultMode.CALLBACK);
                    var invocation = new JobHandler.Invocation(instance, 1, SchedulingExecutionContext.builder().build(), token);
                    if (handler.submit(invocation, Map.of("dataset", scope.key())).phase() != JobHandler.Phase.ACCEPTED)
                        throw new AssertionError("Missing callback acceptance");
                    await(() -> calls.get() >= 1);
                    try {
                        business.cleanup(scope);
                        throw new AssertionError("Pending callback dataset was deleted");
                    } catch (IllegalStateException expected) { }
                }
                accepting.set(true);
                try (var restarted = new ExampleTransports(new ExampleJobStore(source), null, secret, cipher, receiver)) {
                    await(() -> "ACKNOWLEDGED".equals(jdbc.queryForObject("SELECT `state` FROM `example_callback_outbox` WHERE `tenant_id` IS NULL AND `dataset_key`=?", String.class, scope.key())));
                    String stored = jdbc.queryForObject("SELECT `token_cipher` FROM `example_callback_outbox` WHERE `tenant_id` IS NULL AND `dataset_key`=?", String.class, scope.key());
                    if (stored.contains(token) || effects.size() != 1 || calls.get() < 2) throw new AssertionError("Cipher/retry/idempotency failed");
                    restarted.call(mode, new ExampleTransports.Request("callback", instance, 1, null, null, false, token, null), secret);
                    if (effects.size() != 1) throw new AssertionError("Duplicate callback repeated effect");
                    try {
                        restarted.call(mode, new ExampleTransports.Request("callback", instance, 1, null, null, false, "wrong", null), secret);
                        throw new AssertionError("Wrong callback token accepted");
                    } catch (SecurityException expected) { }
                    catch (io.grpc.StatusRuntimeException expected) {
                        if (expected.getStatus().getCode() != io.grpc.Status.Code.PERMISSION_DENIED) throw expected;
                    }
                }
                System.out.println("PASS " + mode + " callback encrypted outbox, restart redelivery, duplicate and wrong-token denial (controlled receiver)");
            } finally { business.cleanup(scope); }
        }
    }
    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) throw new AssertionError("Callback timeout");
            Thread.sleep(50);
        }
    }
}
