package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable DRAIN barrier. Does not interrupt running handlers or implement checkpoint pause. */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChainRunControlService {
    /** Run control commands deliberately exclude force termination and checkpoint resume. */
    public enum Action { PAUSE, RESUME }

    /** Optimistic command version is the latest ledger id, zero before the first command. */
    public record Request(@NotNull UUID commandId, @NotNull Action action,
                          @PositiveOrZero long expectedVersion,
                          @NotBlank @Size(max = 512) String reason) { }

    /** Own pause and inherited barrier are separate so parent resume cannot clear child pause. */
    public record Status(long version, String phase, boolean inheritedPause, long activeExecutions, String runStatus) { }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public ChainRunControlService(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private List<Long> ancestry(Long runId, Long tenant) {
        List<Long> path = new ArrayList<>();
        Long cursor = runId;
        while (cursor != null) {
            if (path.contains(cursor) || path.size() >= 16) {
                throw SchedulingExceptions.conflict("任务链运行父子关系无效");
            }
            path.add(cursor);
            var rows = jdbc.queryForList("""
                    SELECT r.parent_instance_id,i.chain_run_id AS parent_run
                    FROM scheduling_chain_run r LEFT JOIN scheduling_task_instance i
                      ON i.id=r.parent_instance_id AND i.tenant_id <=> r.tenant_id
                    WHERE r.id=? AND r.tenant_id <=> ?
                    """, cursor, tenant);
            if (rows.size() != 1) {
                throw SchedulingExceptions.notFound("任务链运行不存在");
            }
            var row = rows.getFirst();
            if (row.get("parent_instance_id") != null && row.get("parent_run") == null) {
                throw SchedulingExceptions.conflict("任务链运行父节点缺失");
            }
            cursor = row.get("parent_run") == null ? null : ((Number) row.get("parent_run")).longValue();
        }
        Collections.reverse(path);
        return path;
    }

    private List<Long> lockTree(Long runId, Long tenant) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Run barrier requires a transaction");
        }
        List<Long> path = ancestry(runId, tenant);
        // All starts, child creation and commands serialize on the same immutable root run.
        jdbc.queryForObject("SELECT id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",
                Long.class, path.getFirst(), tenant);
        return path;
    }

    /** Application PEP locks the immutable ancestry before any consistent-read snapshot opens. */
    void lockForAuthorization(long chain, long run, Long tenant) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Run authorization requires owned transaction");
        List<Long> path = new ArrayList<>(); Long cursor = run;
        while (cursor != null) {
            if (path.contains(cursor) || path.size() >= 16) throw SchedulingExceptions.conflict("Invalid run ancestry");
            path.add(cursor);
            var rows = jdbc.queryForList("SELECT chain_id,parent_instance_id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR SHARE", cursor, tenant);
            if (rows.size()!=1 || (cursor==run && ((Number)rows.getFirst().get("chain_id")).longValue()!=chain)) throw SchedulingExceptions.notFound("Run unavailable in current scope");
            Object parent = rows.getFirst().get("parent_instance_id");
            if (parent==null) cursor=null;
            else {
                var parents=jdbc.queryForList("SELECT chain_run_id FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR SHARE",Long.class,parent,tenant);
                if(parents.size()!=1||parents.getFirst()==null) throw SchedulingExceptions.conflict("Missing run parent");
                cursor=parents.getFirst();
            }
        }
        jdbc.queryForObject("SELECT id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",Long.class,path.getLast(),tenant);
    }

    private Map<String, Object> latest(Long run, Long tenant) {
        var rows = jdbc.queryForList("""
                SELECT id,action,phase FROM scheduling_run_control
                WHERE chain_run_id=? AND tenant_id <=> ? ORDER BY id DESC LIMIT 1
                """, run, tenant);
        return rows.isEmpty() ? Map.of() : rows.getFirst();
    }

    private boolean paused(Long run, Long tenant) {
        return "PAUSE".equals(latest(run, tenant).get("action"));
    }

    /** 只读能力投影；实际恢复仍须在派发事务中重新获取根运行锁。 */
    public boolean isDispatchPaused(Long run, Long tenant) {
        return run != null && ancestry(run, tenant).stream().anyMatch(id -> paused(id, tenant));
    }

    private boolean pausedForDispatch(Long run, Long tenant) {
        // Current read: ancestry lookup may already have opened a MySQL REPEATABLE READ snapshot
        // before waiting for the root lock. Never dispatch using that older ledger snapshot.
        var actions = jdbc.queryForList("""
                SELECT action FROM scheduling_run_control
                WHERE chain_run_id=? AND tenant_id <=> ? ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, String.class, run, tenant);
        return !actions.isEmpty() && "PAUSE".equals(actions.getFirst());
    }

    /** Called inside reservation/start transaction before acquiring task or instance locks. */
    public boolean lockAndAllowDispatch(Long run, Long tenant) {
        if (run == null) {
            return true;
        }
        for (Long ancestor : lockTree(run, tenant)) {
            if (pausedForDispatch(ancestor, tenant)) {
                return false;
            }
        }
        return true;
    }

    private long activeExecutions(Long run, Long tenant) {
        return jdbc.queryForObject("""
                WITH RECURSIVE subtree AS (
                  SELECT id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ?
                  UNION ALL
                  SELECT c.id FROM scheduling_chain_run c
                    JOIN scheduling_task_instance p ON p.id=c.parent_instance_id AND p.tenant_id <=> c.tenant_id
                    JOIN subtree s ON s.id=p.chain_run_id WHERE c.tenant_id <=> ?
                )
                SELECT COUNT(*) FROM scheduling_task_instance i JOIN subtree s ON s.id=i.chain_run_id
                WHERE i.tenant_id <=> ? AND (i.execution_active=TRUE OR (i.node_type='TASK' AND i.status='RUNNING'))
                  AND NOT EXISTS (SELECT 1 FROM scheduling_handler_execution h
                    WHERE h.instance_id=i.id AND h.tenant_id <=> i.tenant_id AND h.attempt_no=i.attempt_no
                      AND h.phase='PAUSED' AND h.local_exited=TRUE AND h.consumed=FALSE
                      AND EXISTS (SELECT 1 FROM scheduling_handler_control c
                        WHERE c.instance_id=h.instance_id AND c.tenant_id <=> h.tenant_id
                          AND c.attempt_no=h.attempt_no AND c.execution_epoch=h.execution_epoch AND c.phase='PAUSED'))
                """, Long.class, run, tenant, tenant, tenant);
    }

    /** Read-only projection; confirmation is persisted by the coordinator, not this GET path. */
    @Transactional(readOnly = true)
    Status status(Long run, Long tenant) {
        List<Long> path = ancestry(run, tenant);
        var state = latest(run, tenant);
        boolean inherited = path.stream().filter(id -> !id.equals(run)).anyMatch(id -> paused(id, tenant));
        return new Status(state.isEmpty() ? 0 : ((Number) state.get("id")).longValue(),
                state.isEmpty() ? "NONE" : state.get("phase").toString(), inherited, activeExecutions(run, tenant),
                jdbc.queryForObject("SELECT status FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ?", String.class, run, tenant));
    }

    /** Persists a scoped, idempotent command; PAUSE is DRAIN, not handler checkpoint pause. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    Status command(Long run, Long tenant, Request request, String actor) {
        List<Long> path = lockTree(run, tenant);
        var previous = jdbc.queryForList("""
                SELECT chain_run_id,action,reason,actor FROM scheduling_run_control
                WHERE tenant_id <=> ? AND command_id=?
                """, tenant, request.commandId().toString());
        if (!previous.isEmpty()) {
            var old = previous.getFirst();
            if (((Number) old.get("chain_run_id")).longValue() != run
                    || !Objects.equals(old.get("action"), request.action().name())
                    || !Objects.equals(old.get("reason"), request.reason())
                    || !Objects.equals(old.get("actor"), actor)) {
                throw SchedulingExceptions.conflict("控制请求幂等标识已被使用");
            }
            return status(run, tenant);
        }
        Status current = status(run, tenant);
        if (current.version() != request.expectedVersion()) {
            throw SchedulingExceptions.conflict("运行控制状态已变化，请刷新");
        }
        String runStatus = jdbc.queryForObject("SELECT status FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ?",
                String.class, run, tenant);
        if (!"RUNNING".equals(runStatus)) {
            throw SchedulingExceptions.conflict("只有运行中的任务链支持排空暂停或恢复");
        }
        if (request.action() == Action.RESUME && (!"PAUSED".equals(current.phase())
                || current.activeExecutions() != 0 || path.stream().filter(id -> !id.equals(run)).anyMatch(id -> paused(id, tenant)))) {
            throw SchedulingExceptions.conflict("运行尚未确认暂停，或父运行仍处于暂停状态");
        }
        if (request.action() == Action.PAUSE && paused(run, tenant)) {
            throw SchedulingExceptions.conflict("运行已请求暂停，请刷新状态");
        }
        String phase = request.action() == Action.RESUME ? "RESUMED"
                : current.activeExecutions() == 0 ? "PAUSED" : "PAUSING";
        jdbc.update("""
                INSERT INTO scheduling_run_control(tenant_id,chain_run_id,command_id,action,phase,reason,actor)
                VALUES(?,?,?,?,?,?,?)
                """, tenant, run, request.commandId().toString(), request.action().name(), phase, request.reason(), actor);
        return status(run, tenant);
    }

    /** Keeps observing active local/remote executions while dispatch remains blocked. */
    @Scheduled(fixedDelay = 1000)
    public void confirmDrainedRuns() {
        for (var row : jdbc.queryForList("SELECT id,chain_run_id,tenant_id FROM scheduling_run_control WHERE phase='PAUSING' ORDER BY id LIMIT 100")) {
            transaction.executeWithoutResult(tx -> {
                Long run = ((Number) row.get("chain_run_id")).longValue();
                Long tenant = row.get("tenant_id") == null ? null : ((Number) row.get("tenant_id")).longValue();
                lockTree(run, tenant);
                if (activeExecutions(run, tenant) == 0) {
                    jdbc.update("UPDATE scheduling_run_control SET phase='PAUSED' WHERE id=? AND tenant_id <=> ? AND phase='PAUSING'",
                            row.get("id"), tenant);
                }
            });
        }
    }
}
