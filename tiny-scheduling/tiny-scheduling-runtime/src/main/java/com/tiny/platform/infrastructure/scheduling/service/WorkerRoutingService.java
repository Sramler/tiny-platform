package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;

/** Shared-DB pull routing. Called inside the same task-row-lock transaction as reservation. */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkerRoutingService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TaskExecutorRegistry registry;
    @Value("${scheduling.worker.name:}") private String name;
    @Value("${scheduling.worker.route-heartbeat-timeout-sec:20}") private int heartbeatTimeout;
    @Value("${scheduling.worker.retire-after-sec:3600}") private int retireAfterSeconds = 3600;

    public WorkerRoutingService(JdbcTemplate jdbc, ObjectMapper mapper, TaskExecutorRegistry registry) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.registry = registry;
    }

    public void heartbeat(String workerId) {
        jdbc.update("""
                INSERT INTO scheduling_worker_node(worker_id, node_name, capabilities, heartbeat_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE capabilities = VALUES(capabilities), heartbeat_at = CURRENT_TIMESTAMP(6)
                """, workerId, name == null || name.isBlank() ? workerId : name, mapper.writeValueAsString(registry.routingCapabilities()));
    }

    public void unregister(String workerId) {
        // A shutdown hook is not proof that all execution threads have exited.
        jdbc.update("""
                DELETE n FROM scheduling_worker_node n WHERE n.worker_id = ?
                AND NOT EXISTS (SELECT 1 FROM scheduling_task_instance i
                  WHERE (i.locked_by=n.worker_id OR i.routed_worker_id=n.worker_id)
                    AND (i.status IN ('RESERVED','RUNNING') OR i.execution_active=TRUE))
                """, workerId);
    }

    /** Retire discovery metadata only. Heartbeat resumption re-registers the process via upsert. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void retireStaleWorkers() {
        if (retireAfterSeconds <= 0) {
            return;
        }
        int grace = Math.max(retireAfterSeconds, Math.max(60, heartbeatTimeout * 3));
        int retired = jdbc.update("""
                DELETE n FROM scheduling_worker_node n
                WHERE n.heartbeat_at < TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                AND NOT EXISTS (SELECT 1 FROM scheduling_task_instance i
                  WHERE (i.locked_by=n.worker_id OR i.routed_worker_id=n.worker_id)
                    AND (i.status IN ('RESERVED','RUNNING') OR i.execution_active=TRUE))
                """, -grace);
        if (retired > 0) {
            org.slf4j.LoggerFactory.getLogger(getClass()).info(
                    "已退役 {} 条空闲失联 Worker 注册记录，心跳宽限 {} 秒；未修改任务或执行锁", retired, grace);
        }
    }

    public boolean accepts(SchedulingTaskInstance instance, String workerId, SchedulingTaskExecutionSnapshot snapshot) {
        String strategyName = snapshot != null && snapshot.getTask() != null ? snapshot.getTask().getRouteStrategy() : null;
        TaskRouteStrategy strategy = strategyName == null ? TaskRouteStrategy.FIRST : TaskRouteStrategy.valueOf(strategyName);
        String executor = snapshot != null && snapshot.getTaskType() != null ? snapshot.getTaskType().getExecutor() : null;
        if (executor == null) {
            // Compatibility with pre-snapshot tasks; resolve only within the execution's runtime scope.
            List<String> executors = jdbc.query("""
                    SELECT COALESCE(NULLIF(t.executor, ''), tt.executor)
                    FROM scheduling_task t LEFT JOIN scheduling_task_type tt ON tt.id = t.type_id AND tt.tenant_id <=> t.tenant_id
                    WHERE t.id = ? AND t.tenant_id <=> ?
                    """, (rs, row) -> rs.getString(1), instance.getTaskId(), instance.getTenantId());
            executor = executors.isEmpty() ? null : executors.getFirst();
        }
        if (executor == null) return false;
        String capability = executor;
        String scope = instance.getTenantId() == null ? "PLATFORM" : "TENANT:" + instance.getTenantId();
        List<TaskRouteSelector.Node> candidates = jdbc.query("""
                SELECT n.worker_id, n.node_name, n.capabilities, COALESCE(s.dispatch_count, 0) dispatch_count, s.last_dispatch_at,
                  (SELECT COUNT(*) FROM scheduling_task_instance i WHERE i.locked_by = n.worker_id
                     AND i.task_id = ? AND i.tenant_id <=> ? AND i.status IN ('RESERVED','RUNNING')) active_count
                FROM scheduling_worker_node n LEFT JOIN scheduling_route_stat s ON s.worker_id = n.worker_id
                    AND s.task_id = ? AND s.tenant_id <=> ?
                WHERE n.heartbeat_at >= TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                ORDER BY n.node_name, n.worker_id
                """, (rs, row) -> {
            var scopes = mapper.readTree(rs.getString("capabilities")).get(capability);
            boolean eligible = scopes != null && scopes.isArray() && java.util.stream.StreamSupport.stream(scopes.spliterator(), false)
                    .anyMatch(value -> Set.of("*", scope).contains(value.asString()));
            if (!eligible) return null;
            var last = rs.getTimestamp("last_dispatch_at");
            return new TaskRouteSelector.Node(rs.getString("worker_id"), rs.getString("node_name"), rs.getLong("dispatch_count"),
                    last == null ? null : last.toLocalDateTime(), rs.getLong("active_count"));
        }, instance.getTaskId(), instance.getTenantId(), instance.getTaskId(), instance.getTenantId(), -Math.max(10, heartbeatTimeout));
        candidates = candidates.stream().filter(java.util.Objects::nonNull).toList();
        Long sequence = jdbc.queryForObject("SELECT COALESCE(SUM(dispatch_count), 0) FROM scheduling_route_stat WHERE task_id = ? AND tenant_id <=> ?",
                Long.class, instance.getTaskId(), instance.getTenantId());
        return TaskRouteSelector.select(strategy, candidates, instance.getTaskId(), sequence == null ? 0 : sequence)
                .map(node -> node.id().equals(workerId)).orElse(false);
    }

    /** 手动触发前校验在线 Worker 的执行能力；不依赖当前 API 节点是否承载该 Handler。 */
    public boolean hasCompatibleWorker(String executor, Long tenantId) {
        if (executor == null || executor.isBlank()) return false;
        String scope = tenantId == null ? "PLATFORM" : "TENANT:" + tenantId;
        return jdbc.query("""
                SELECT capabilities FROM scheduling_worker_node
                WHERE heartbeat_at >= TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                """, (rs, row) -> rs.getString(1), -Math.max(10, heartbeatTimeout)).stream().anyMatch(json -> {
            var capabilities = mapper.readTree(json).get(executor);
            return capabilities != null && capabilities.isArray()
                    && java.util.stream.StreamSupport.stream(capabilities.spliterator(), false)
                    .anyMatch(value -> "*".equals(value.asString()) || scope.equals(value.asString()));
        });
    }

    public void recordReservation(SchedulingTaskInstance instance, String workerId) {
        jdbc.update("UPDATE scheduling_task_instance SET routed_worker_id = ? WHERE id = ? AND tenant_id <=> ?", workerId,
                instance.getId(), instance.getTenantId());
        jdbc.update("""
                INSERT INTO scheduling_route_stat(task_id, worker_id, tenant_id, dispatch_count, last_dispatch_at)
                VALUES (?, ?, ?, 1, CURRENT_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE
                dispatch_count = dispatch_count + 1, last_dispatch_at = CURRENT_TIMESTAMP(6)
                """, instance.getTaskId(), workerId, instance.getTenantId());
    }
}
