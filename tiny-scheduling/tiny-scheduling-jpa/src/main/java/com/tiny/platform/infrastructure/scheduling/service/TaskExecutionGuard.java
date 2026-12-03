package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** Execution liveness is independent of Future cancellation and logical terminal status. Fail closed on lost acknowledgement. */
@Component
@ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class TaskExecutionGuard {
    private final JdbcTemplate jdbc;
    public TaskExecutionGuard(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public void active(SchedulingTaskInstance instance, boolean active) {
        if (!active) {
            var lease=instance.getExecutionLease();
            if(lease==null)throw new SecurityException("Physical exit requires the original native execution capability");
            if(instance.getPhysicalExecutionEpoch()!=null)jdbc.update("""
                UPDATE scheduling_handler_execution h SET local_exited=TRUE
                WHERE h.instance_id=? AND h.attempt_no=? AND h.tenant_id <=> ? AND h.execution_epoch=?
                  AND EXISTS(SELECT 1 FROM scheduling_execution_lease l WHERE l.instance_id=h.instance_id
                    AND l.delegation_id=? AND l.worker_id=? AND l.epoch=? AND l.input_hash=?)
                """,instance.getId(),instance.getAttemptNo(),instance.getTenantId(),instance.getPhysicalExecutionEpoch(),lease.delegationId().toString(),lease.worker(),lease.epoch(),lease.inputHash());
            Long pending = jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ? AND consumed=FALSE",
                    Long.class, instance.getId(), instance.getTenantId());
            if (pending != null && pending > 0) return;
        }
        var lease=instance.getExecutionLease();if(lease==null)throw new SecurityException("Execution occupancy requires native capability");
        jdbc.update("""
            UPDATE scheduling_task_instance i SET execution_active=? WHERE i.id=? AND i.tenant_id <=> ? AND i.attempt_no=?
              AND i.authorization_delegation_id=? AND EXISTS(SELECT 1 FROM scheduling_execution_lease l
                WHERE l.instance_id=i.id AND l.delegation_id=? AND l.worker_id=? AND l.epoch=? AND l.input_hash=?)
            """,active,instance.getId(),instance.getTenantId(),instance.getAttemptNo(),lease.delegationId().toString(),lease.delegationId().toString(),lease.worker(),lease.epoch(),lease.inputHash());
    }
    public boolean coverRequested(SchedulingTaskInstance instance) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT cover_requested FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",
                Boolean.class, instance.getId(), instance.getTenantId()));
    }
    public boolean active(SchedulingTaskInstance instance) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",
                Boolean.class, instance.getId(), instance.getTenantId()));
    }
    /** Called under task-row lock. COVER has no implicit authority to mutate another instance. */
    public boolean blocked(SchedulingTaskInstance instance, String strategy, String concurrency) {
        if (active(instance)) return true;
        if (!"SINGLETON".equals(concurrency)) return false;
        if ("COVER".equals(strategy)) {
            // Task execution authority is not authority over another instance, including another queued actor.
            Long targets=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=? AND tenant_id <=> ? AND id<? AND (execution_active=TRUE OR status IN ('PENDING','RESERVED','RUNNING'))",Long.class,instance.getTaskId(),instance.getTenantId(),instance.getId());
            if(targets!=null && targets>0){
                jdbc.update("UPDATE scheduling_task_instance SET error_message='COVER_CONTROL_REQUIRED: 旧实例需要独立控制授权及退出确认，任务执行许可不能终止其他实例' WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND status='PENDING'",instance.getId(),instance.getTenantId(),instance.getAttemptNo());
                return true;
            }
        }
        Long live = jdbc.queryForObject("""
                SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=? AND tenant_id <=> ? AND id<>?
                AND (execution_active=TRUE OR status IN ('RESERVED','RUNNING'))
                """, Long.class, instance.getTaskId(), instance.getTenantId(), instance.getId());
        if ("WAIT".equals(strategy)) {
            // A scheduled-but-not-ready CHAIN node or delayed retry must not obstruct the runnable queue.
            Long earlier = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=? AND tenant_id <=> ? AND id < ?
                    AND status='PENDING' AND scheduled_at IS NOT NULL AND scheduled_at <= NOW()
                    AND (next_retry_at IS NULL OR next_retry_at <= NOW())
                    """, Long.class, instance.getTaskId(), instance.getTenantId(), instance.getId());
            return (live != null && live > 0) || (earlier != null && earlier > 0);
        }
        // DISCARD uses its existing atomic failure/history path; active orphan guards are checked there as well.
        return false;
    }
}
