package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Read-only infrastructure inventory. A missing heartbeat is suspicion, never proof of process exit. */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingClusterMonitor {
    private final JdbcTemplate jdbc;
    private final int heartbeatTimeout;
    private final tools.jackson.databind.ObjectMapper mapper;
    @Value("${scheduling.worker.lock-timeout-sec:300}")
    private int executionTimeout = 300;

    public SchedulingClusterMonitor(JdbcTemplate jdbc,
            @Value("${scheduling.worker.route-heartbeat-timeout-sec:20}") int heartbeatTimeout) {
        this(jdbc, heartbeatTimeout, new tools.jackson.databind.ObjectMapper());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SchedulingClusterMonitor(JdbcTemplate jdbc,
            @Value("${scheduling.worker.route-heartbeat-timeout-sec:20}") int heartbeatTimeout,
            tools.jackson.databind.ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.heartbeatTimeout = Math.max(10, heartbeatTimeout);
        this.mapper = mapper;
    }

    /** Only PLATFORM may inspect infrastructure; no task parameters, credentials or error stacks are returned. */
    Map<String, Object> snapshot(String schedulerName) {
        if (!TenantContext.isPlatformScope() || TenantContext.getActiveTenantId() != null) {
            throw SchedulingExceptions.operationNotAllowed("集群基础设施仅允许 PLATFORM 作用域查看");
        }
        var schedulers = jdbc.queryForList("""
                SELECT INSTANCE_NAME AS instanceId, LAST_CHECKIN_TIME AS lastCheckinEpochMs,
                       CHECKIN_INTERVAL AS checkinIntervalMs,
                       CASE WHEN LAST_CHECKIN_TIME >= UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000
                            - GREATEST(CHECKIN_INTERVAL*3,60000) THEN 'ONLINE' ELSE 'SUSPECT' END AS status
                FROM QRTZ_SCHEDULER_STATE WHERE SCHED_NAME=? ORDER BY INSTANCE_NAME LIMIT 200
                """, schedulerName);
        var workers = jdbc.queryForList("""
                SELECT n.worker_id AS workerId, n.node_name AS nodeName, n.heartbeat_at AS heartbeatAt,
                       CASE WHEN n.heartbeat_at >= TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                            THEN 'ONLINE' ELSE 'SUSPECT' END AS status,
                       (SELECT COUNT(*) FROM scheduling_task_instance i WHERE i.locked_by=n.worker_id
                         AND (i.status IN ('RESERVED','RUNNING') OR i.execution_active=TRUE)) AS activeExecutions
                FROM scheduling_worker_node n ORDER BY n.heartbeat_at DESC, n.worker_id LIMIT 200
                """, -heartbeatTimeout);
        var runtimeNodes = jdbc.query("""
                SELECT application_id, worker_id, snapshot, heartbeat_at,
                  CASE WHEN heartbeat_at >= TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                       THEN 'ONLINE' ELSE 'SUSPECT' END AS status
                FROM scheduling_runtime_node ORDER BY heartbeat_at DESC LIMIT 200
                """, (rs, row) -> Map.of("applicationId", rs.getString("application_id"),
                "workerId", rs.getString("worker_id"), "heartbeatAt", rs.getTimestamp("heartbeat_at").toString(),
                "status", rs.getString("status"), "runtime", mapper.readTree(rs.getString("snapshot"))), -heartbeatTimeout);
        // Durable task-instance state is the source; historical retries are not counted as terminal failures.
        var failures = jdbc.queryForList("""
                SELECT id AS instanceId, task_id AS taskId, chain_run_id AS runId, updated_at AS updatedAt,
                       'TASK_FAILED' AS kind
                FROM scheduling_task_instance WHERE tenant_id IS NULL AND status='FAILED'
                  AND updated_at >= TIMESTAMPADD(HOUR,-24,CURRENT_TIMESTAMP)
                ORDER BY updated_at DESC,id DESC LIMIT 100
                """);
        var blocked = jdbc.queryForList("""
                SELECT id AS instanceId, task_id AS taskId, chain_run_id AS runId, 'EXIT_UNCONFIRMED' AS kind
                FROM scheduling_task_instance WHERE tenant_id IS NULL AND execution_active=TRUE
                  AND lock_time < TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP)
                ORDER BY lock_time,id LIMIT 100
                """, -Math.max(30, executionTimeout));
        // Business aggregates remain platform-scoped, unlike infrastructure inventory.
        var backlog = jdbc.queryForMap("""
                SELECT COUNT(*) AS dueSchedules,
                  COALESCE(MAX(TIMESTAMPDIFF(SECOND,next_trigger_at,CURRENT_TIMESTAMP)),0) AS oldestDueSeconds,
                  (SELECT COUNT(*) FROM scheduling_task_instance WHERE tenant_id IS NULL AND status='PENDING') AS pendingExecutions
                FROM scheduling_task WHERE tenant_id IS NULL AND enabled=TRUE AND auto_schedule_enabled=TRUE
                  AND next_trigger_at <= CURRENT_TIMESTAMP
                """);
        return Map.of("observedAt", jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(3)", String.class),
                "schedulerNodes", schedulers, "workerNodes", workers, "runtimeNodes", runtimeNodes, "platformBacklog", backlog,
                "failureAlerts", failures, "blockedAlerts", blocked,
                "workerHeartbeatTimeoutSeconds", heartbeatTimeout,
                "notificationMode", "DASHBOARD_ONLY",
                "legacyTaskPolicyCount", jdbc.queryForObject("""
                        SELECT COUNT(*) FROM scheduling_task
                        WHERE concurrency_policy IS NULL OR concurrency_policy <> 'SINGLETON'
                        """, Long.class));
    }
}
