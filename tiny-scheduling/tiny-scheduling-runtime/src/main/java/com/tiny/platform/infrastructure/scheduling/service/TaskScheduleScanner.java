package com.tiny.platform.infrastructure.scheduling.service;

import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.LoggerFactory;

/** Discovery is cross-scope; dispatch always locks and revalidates the explicit persisted scope. */
@Component
@ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class TaskScheduleScanner {
    @org.springframework.beans.factory.annotation.Value("${scheduling.dispatcher.enabled:true}")
    private boolean dispatcherEnabled = true;
    private final JdbcTemplate jdbc;
    private final SchedulingService scheduling;
    private volatile String lastSuccessAt = "";
    private final java.util.concurrent.atomic.AtomicLong failureCount = new java.util.concurrent.atomic.AtomicLong();

    /** No task identifiers or errors are exported as infrastructure telemetry. */
    public java.util.Map<String, Object> runtimeSnapshot() {
        return java.util.Map.of("enabled", dispatcherEnabled, "lastSuccessAt", lastSuccessAt,
                "failureCount", failureCount.get());
    }
    public TaskScheduleScanner(JdbcTemplate jdbc, SchedulingService scheduling) {
        this.jdbc = jdbc; this.scheduling = scheduling;
    }
    @Scheduled(fixedDelay=1000)
    public void scan() {
        if (!dispatcherEnabled) {
            return;
        }
        try {
        var due = jdbc.query("""
                SELECT t.id, t.tenant_id FROM scheduling_task t WHERE t.enabled=1 AND t.auto_schedule_enabled=1 AND t.next_trigger_at <= NOW()
                AND NOT EXISTS (SELECT 1 FROM tenant tenant WHERE tenant.id=t.tenant_id AND tenant.lifecycle_status IN ('FROZEN','DECOMMISSIONED'))
                ORDER BY t.next_trigger_at,t.id LIMIT 100
                """,
                (rs, row) -> new Candidate(rs.getLong(1), rs.getObject(2, Long.class)));
        for (var task : due) {
            try { scheduling.fireScheduledTask(task.id(), task.tenantId()); }
            catch (Exception e) { failureCount.incrementAndGet(); LoggerFactory.getLogger(getClass()).warn("任务计划派发失败 taskId={}, tenantId={}, type={}", task.id(), task.tenantId(), e.getClass().getSimpleName()); }
        }
        lastSuccessAt = java.time.Instant.now().toString();
        } catch (RuntimeException e) {
            failureCount.incrementAndGet();
            throw e;
        }
    }
    private record Candidate(Long id, Long tenantId) {}
}
