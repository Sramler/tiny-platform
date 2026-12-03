package com.tiny.platform.examples.schedulinghandler;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.ObjectMapper;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in real loopback HTTP/2, HTTP, OS process; not part of the default fast unit suite. */
@EnabledIfEnvironmentVariable(named = "JOB_HANDLER_DEMO_TEST", matches = "1")
class JobHandlerDemoRuntimeTest {
    @Test void allEightModesReturnRealBusinessResultAndAsyncCallbacks() throws Exception {
        var results = new ConcurrentHashMap<Long, JobHandler.Observation>();
        var callbacks = new CountDownLatch(4);
        try (var runtime = new JobHandlerDemoRuntime(new ObjectMapper(), (id, attempt, tenant, token, result) -> {
            assertNull(tenant); assertEquals("test-secret", token); assertEquals(1, attempt);
            results.put(id, result); callbacks.countDown(); return true;
        })) {
            long id = 1;
            for (var mode : JobHandler.Mode.values()) {
                for (boolean async : new boolean[]{false, true}) {
                    var handler = runtime.handler(mode, async);
                    var invocation = new JobHandler.Invocation(id++, 1, SchedulingExecutionContext.builder().build(), "test-secret");
                    var result = handler.submit(invocation, Map.of("left", 17, "right", 25, "delayMs", 100));
                    assertEquals(async ? JobHandler.Phase.ACCEPTED : JobHandler.Phase.SUCCESS, result.phase());
                    if (!async) assertEquals(42, ((Map<?, ?>) result.result()).get("sum"));
                    assertThrows(SecurityException.class, () -> handler.query(1L, 1, 9L, null));
                }
            }
            assertTrue(callbacks.await(10, TimeUnit.SECONDS));
            assertEquals(4, results.size());
            results.values().forEach(result -> {
                assertEquals(JobHandler.Phase.SUCCESS, result.phase());
                assertEquals(42, ((Map<?, ?>) result.result()).get("sum"));
            });
            try (var client = HttpClient.newHttpClient()) {
                var denied = client.send(HttpRequest.newBuilder(runtime.httpUri()).timeout(Duration.ofSeconds(2))
                        .POST(HttpRequest.BodyPublishers.ofString("{\"secret\":\"bad\"}")).build(), HttpResponse.BodyHandlers.discarding());
                assertEquals(403, denied.statusCode());
            }
        }
    }

    @Test void cancellationWaitsForBusinessExitAndFailureRemainsFailure() throws Exception {
        var result = new CompletableFuture<JobHandler.Observation>();
        try (var runtime = new JobHandlerDemoRuntime(new ObjectMapper(), (id, attempt, tenant, token, observation) -> {
            result.complete(observation); return true;
        })) {
            var handler = runtime.handler(JobHandler.Mode.HTTP, true);
            var invocation = new JobHandler.Invocation(11L, 1, SchedulingExecutionContext.builder().build(), "test-secret");
            handler.submit(invocation, Map.of("delayMs", 500));
            assertFalse(handler.cancel(11L, 1, null, null).phase().terminal());
            assertEquals(JobHandler.Phase.CANCELLED, result.get(5, TimeUnit.SECONDS).phase());
            var failed = runtime.handler(JobHandler.Mode.GRPC, false).submit(
                    new JobHandler.Invocation(12L, 1, SchedulingExecutionContext.builder().build(), "test-secret"), Map.of("fail", true, "delayMs", 0));
            assertEquals(JobHandler.Phase.FAILED, failed.phase());
            assertEquals("DEMO_REQUESTED_FAILURE", failed.errorCode());
            assertThrows(IllegalArgumentException.class, () -> JobHandlerDemoRuntime.integer(Map.of("left", "1;id"), "left", 0, -100, 100));
        }
    }
}
