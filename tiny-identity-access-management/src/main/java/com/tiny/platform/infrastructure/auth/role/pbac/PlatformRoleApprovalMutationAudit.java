package com.tiny.platform.infrastructure.auth.role.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Before/after evidence in the same transaction as the authorized business mutation. */
public final class PlatformRoleApprovalMutationAudit {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private static final int MAX_ROWS = 1000;
    private static final int MAX_DETAIL_BYTES = 1_048_576;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;

    public PlatformRoleApprovalMutationAudit(DataSource source, EntityManager entityManager,
                                             AuthorizationAuditService audit, ObjectMapper mapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {this.registry=java.util.Objects.requireNonNull(registry);
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(source));
        this.jdbc.setQueryTimeout(5);
        this.jdbc.setMaxRows(MAX_ROWS + 1);
        this.entityManager = Objects.requireNonNull(entityManager);
        this.audit = Objects.requireNonNull(audit);
        this.mapper = Objects.requireNonNull(mapper);
    }

    /** Invoked only inside the final authorized callback, after policy and target locks. */
    public <T> T execute(Invocation invocation, long epoch, long target, long role,
                         Long requestId, String assignmentAction, Supplier<T> operation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Mutation audit requires the owning writable transaction");
        }
        entityManager.flush();
        var before = snapshot(target, role, requestId, assignmentAction);
        T result = operation.get();
        entityManager.flush();
        var after = snapshot(target, role, requestId, assignmentAction);
        byte[] detail = mapper.writeValueAsBytes(Map.of("schemaVersion", 1, "policyEpoch", epoch,
            "executionPoint", invocation.executionPoint(), "resourceId", invocation.resourceId(),
            "before", before, "after", after));
        if (detail.length > MAX_DETAIL_BYTES) {
            throw new IllegalStateException("Mutation audit evidence exceeds byte budget");
        }
        audit.logPbacMutation(target, role,
            registry.requireExecutionPoint(invocation.executionPoint()).action(),
            new String(detail, java.nio.charset.StandardCharsets.UTF_8), before.equals(after));
        return result;
    }

    private Map<String, List<Map<String, Object>>> snapshot(long target, long role, Long id, String action) {
        String columns = "SELECT id,target_user_id,role_id,action_type,status,requested_by,requested_at,"
            + "requested_end_time,target_assignment_id,target_assignment_revision,reviewed_by,reviewed_at,reason,review_comment,applied_at,apply_error FROM platform_role_assignment_request ";
        var requests = id != null
            ? jdbc.queryForList(columns + "WHERE id=? FOR UPDATE", id)
            : jdbc.queryForList(columns + "WHERE target_user_id=? AND role_id=? AND action_type=? AND status='PENDING' ORDER BY id FOR UPDATE",
                target, role, action);
        var assignments = jdbc.queryForList("SELECT id,principal_type,principal_id,role_id,scope_type,tenant_id,scope_id,status,"
            + "start_time,end_time,granted_by,granted_at,updated_at FROM role_assignment "
            + "WHERE principal_type='USER' AND principal_id=? AND role_id=? AND scope_type='PLATFORM' "
            + "AND tenant_id IS NULL AND scope_id IS NULL ORDER BY id FOR SHARE", target, role);
        if (requests.size() > MAX_ROWS || assignments.size() > MAX_ROWS) {
            throw new IllegalStateException("Mutation audit evidence exceeds row budget");
        }
        return Map.of("requests", requests, "assignments", assignments);
    }
}
