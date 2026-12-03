package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulingRuntimeReporterTest {
    @Test void reportsRealProcessIdentityWithoutCommandLineOrCredentials() {
        var identity = SchedulingRuntimeReporter.processIdentity();
        assertThat(identity).containsOnlyKeys("hostName", "pid", "startedAt");
        assertThat(identity.get("hostName")).isNotBlank();
        assertThat(identity.get("pid")).isEqualTo(Long.toString(ProcessHandle.current().pid()));
        assertThat(java.time.Instant.parse(identity.get("startedAt"))).isBeforeOrEqualTo(java.time.Instant.now());
    }
    @Test void reportsRolesAndStopsPublishingAfterClose() {
        var jdbc = mock(JdbcTemplate.class);
        var worker = mock(TaskWorkerService.class);
        var scanner = mock(TaskScheduleScanner.class);
        var registry = mock(TaskExecutorRegistry.class);
        @SuppressWarnings("unchecked") ObjectProvider<Scheduler> scheduler = mock(ObjectProvider.class);
        when(worker.runtimeSnapshot()).thenReturn(Map.of("workerId","worker-test","enabled",false));
        when(scanner.runtimeSnapshot()).thenReturn(Map.of("enabled",true));
        var reporter = new SchedulingRuntimeReporter(jdbc,new ObjectMapper(),worker,scanner,registry,scheduler);
        reporter.report();
        verify(jdbc).update(contains("INSERT INTO scheduling_runtime_node"), startsWith("app-"), eq("worker-test"),
                argThat((Object json) -> json.toString().contains("\"capabilities\":{}") && json.toString().contains("UNAVAILABLE")));
        verifyNoInteractions(registry);
        reporter.close();
        clearInvocations(jdbc,worker,scanner);
        reporter.report();
        verifyNoInteractions(jdbc,worker,scanner);
    }

    @Test void capacityUsesActualPoolAndDoesNotInventMetricsForUnknownExecutor() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pool = new ThreadPoolExecutor(1,1,1,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2));
        try {
            pool.execute(() -> { started.countDown(); try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
            assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
            pool.execute(() -> {});
            assertThat(TaskWorkerService.poolSnapshot(pool)).containsEntry("active",1)
                    .containsEntry("queued",1).containsEntry("queueRemaining",1).containsEntry("max",1);
            assertThat(TaskWorkerService.poolSnapshot(mock(ExecutorService.class))).containsEntry("available",false);
        } finally { release.countDown(); pool.shutdownNow(); }
    }
}
