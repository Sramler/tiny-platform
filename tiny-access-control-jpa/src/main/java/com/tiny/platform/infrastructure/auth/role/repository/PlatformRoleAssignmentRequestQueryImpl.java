package com.tiny.platform.infrastructure.auth.role.repository;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.application.pbac.QueryAuthorization;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.hibernate.query.NativeQuery;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.support.TransactionSynchronizationManager;


/** Policy-filtered snapshot pagination, then primary-key-bounded current output validation. */
public class PlatformRoleAssignmentRequestQueryImpl implements PlatformRoleAssignmentRequestQuery {
    private static final Map<PolicyModel.Attribute, String> POLICY_COLUMNS =
        Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), "req.requested_by", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")), "req.reviewed_by", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), "req.target_user_id",
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), "req.status", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), "pr.enabled", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), "req.role_id", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), "req.action_type");
    private static final Map<String, String> SORTS = Map.of("id", "req.id", "requestedAt", "req.requested_at",
        "status", "req.status", "targetUserId", "req.target_user_id", "roleId", "req.role_id");
    private static final String PROJECTION = "req.id AS id,req.target_user_id AS targetUserId,req.role_id AS roleId,"
        + "req.requested_by AS requestedBy,req.reviewed_by AS reviewedBy,req.action_type AS actionType,req.status AS status,"
        + "req.reason AS reason,req.review_comment AS reviewComment,req.apply_error AS applyError,"
        + "req.requested_at AS requestedAt,req.reviewed_at AS reviewedAt,req.applied_at AS appliedAt,"
        + "target_user.username AS targetUsername,req.requested_end_time AS requestedEndTime,"
        + "req.target_assignment_id AS targetAssignmentId,req.target_assignment_revision AS targetAssignmentRevision,"
        + "pr.tenant_id AS roleTenantId,pr.role_level AS roleLevel,pr.enabled AS roleEnabled,"
        + "pr.code AS roleCode,pr.name AS roleName,target_user.id AS targetUserRecordId,"
        + "req.created_at AS createdAt,req.updated_at AS updatedAt,platform_profile.display_name AS targetDisplayName";
    private static final int PROJECTION_SIZE = 26;
    private static final String PROFILE_JOINS =
          " LEFT JOIN platform_user_profile membership ON membership.user_id=target_user.id"
        + " AND target_user.deleted_at IS NULL AND BINARY membership.status<>BINARY 'REMOVED'"
        + " LEFT JOIN user_scope_profile platform_profile ON platform_profile.user_id=membership.user_id"
        + " AND platform_profile.scope_key='PLATFORM' AND BINARY platform_profile.scope_type=BINARY 'PLATFORM'"
        + " AND platform_profile.tenant_id IS NULL";
    private static final String SNAPSHOT_FROM = " FROM platform_role_assignment_request req"
        + " JOIN `role` pr ON pr.id=req.role_id LEFT JOIN `user` target_user ON target_user.id=req.target_user_id";
    private static final String CURRENT_FROM = " FROM platform_role_assignment_request req FORCE INDEX (PRIMARY)"
        + " JOIN `role` pr FORCE INDEX (PRIMARY) ON pr.id=req.role_id"
        + " LEFT JOIN `user` target_user FORCE INDEX (PRIMARY) ON target_user.id=req.target_user_id";
    private final EntityManager entityManager;
    private final OperationRegistry registry;
    public PlatformRoleAssignmentRequestQueryImpl(EntityManager entityManager, OperationRegistry registry) { this.entityManager = entityManager;this.registry=registry; }

    @Override @SuppressWarnings("unchecked")
    public Page<PlatformRoleAssignmentRequest> searchAuthorized(QueryAuthorization authorization, Long requestId, Long targetUserId,
                                                               String status, Pageable pageable) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Authorized query requires owning writable transaction");
        }
        if (pageable.isUnpaged() || pageable.getPageSize() > 200 || pageable.getOffset() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Bounded page of at most 200 rows required");
        }
        var invocation = authorization.invocation();
        boolean detail = invocation.executionPoint().equals("role-approval.detail");
        if (detail ? !java.util.Objects.equals(invocation.resourceId(), java.util.Objects.toString(requestId, null))
            : !invocation.executionPoint().equals("role-approval.list") || requestId != null) {
            throw new IllegalArgumentException("Query resource binding mismatch");
        }
        var operation = registry.requireExecutionPoints(java.util.Set.of("role-approval.list", "role-approval.detail"));
        if (!authorization.request().action().equals(operation.action()) || !authorization.request().resourceType().equals(operation.resourceType())) {
            throw new IllegalArgumentException("Query execution binding mismatch");
        }
        var plan = new SqlPolicyQueryCompiler().compile(authorization.request(), authorization.grants(),
            authorization.release().policies(), authorization.release().platformConstraints(),
            new SqlPolicyQueryCompiler.Bindings("pr.tenant_id", POLICY_COLUMNS, operation.attributeSchema()),
            authorization.validUntil());
        var parameters = new HashMap<>(plan.parameters());
        String predicate = "CAST(pr.role_level AS BINARY)=CAST('PLATFORM' AS BINARY) AND (" + plan.predicate() + ")";
        if (requestId != null) { predicate += " AND req.id=:queryRequestId"; parameters.put("queryRequestId", requestId); }
        if (targetUserId != null) { predicate += " AND req.target_user_id=:queryTarget"; parameters.put("queryTarget", targetUserId); }
        if (status != null) { predicate += " AND CAST(req.status AS BINARY)=CAST(:queryStatus AS BINARY)"; parameters.put("queryStatus", status); }
        String order = pageable.getSort().stream().map(sort -> {
            String column = SORTS.get(sort.getProperty());
            if (column == null || sort.isIgnoreCase() || sort.getNullHandling() != org.springframework.data.domain.Sort.NullHandling.NATIVE) {
                throw new IllegalArgumentException("Unsupported query sort");
            }
            return column + (sort.isAscending() ? " ASC" : " DESC");
        }).collect(java.util.stream.Collectors.joining(","));
        order = order.isEmpty() ? "req.id ASC" : order + ",req.id ASC";
        // Both discovery statements are consistent reads. Neither a large count nor an
        // OFFSET may lock rows that the caller will not receive.
        var count = entityManager.createNativeQuery("SELECT COUNT(*)" + SNAPSHOT_FROM + " WHERE " + predicate);
        parameters.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        var page = rows("SELECT " + PROJECTION + SNAPSHOT_FROM + PROFILE_JOINS + " WHERE " + predicate
            + " ORDER BY " + order + " LIMIT :queryLimit OFFSET :queryOffset", parameters);
        page.setParameter("queryLimit", pageable.getPageSize()); page.setParameter("queryOffset", pageable.getOffset());
        List<Object[]> candidates = page.getResultList();
        if (candidates.isEmpty()) return new PageImpl<>(List.of(), pageable, total);

        var expected = new LinkedHashMap<Long,Object[]>();
        for (Object[] candidate : candidates) {
            if (candidate.length != PROJECTION_SIZE || !(candidate[0] instanceof Long id) || id <= 0
                    || expected.put(id,candidate)!=null) throw changed();
        }
        var currentParameters = new HashMap<>(parameters);
        currentParameters.put("queryPageIds",expected.keySet().stream().sorted().toList());
        // STRAIGHT_JOIN fixes the selected request as the driving table. The primary-key
        // predicate and FOR SHARE are in the same query block; all joined role/user facts
        // are current reads too, with no snapshot subquery or unbounded derived locks.
        List<Object[]> locked;
        try {
            // The source fence is already held. Never wait for a writer which
            // may hold the request and need one of those same source rows.
            locked = rows("SELECT STRAIGHT_JOIN " + PROJECTION + CURRENT_FROM + PROFILE_JOINS
                + " WHERE req.id IN (:queryPageIds) AND " + predicate + " ORDER BY req.id ASC FOR SHARE NOWAIT",
                currentParameters).getResultList();
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && sql.getErrorCode() == 3572) {
                    throw new OptimisticLockingFailureException(
                        "Role approval page is busy; query again", failure);
                }
            }
            throw failure;
        }
        if (locked.size()!=expected.size()) throw changed();
        var current = new HashMap<Long,Object[]>();
        for (Object[] row : locked) {
            if (row.length != PROJECTION_SIZE || !(row[0] instanceof Long id) || !Arrays.deepEquals(expected.get(id),row)
                    || current.put(id,row)!=null) throw changed();
        }
        // Current rows supply the response, after every output, policy, scope and sort fact
        // agrees. Preserve the caller's snapshot sort only after the entire page validates.
        return new PageImpl<>(expected.keySet().stream().map(id -> map(current.get(id))).toList(),pageable,total);
    }

    @SuppressWarnings("unchecked")
    private NativeQuery<Object[]> rows(String sql, Map<String,Object> parameters) {
        NativeQuery<Object[]> page = entityManager.createNativeQuery(sql).unwrap(NativeQuery.class);
        for (String alias : List.of("id", "targetUserId", "roleId", "requestedBy", "reviewedBy")) { page.addScalar(alias, Long.class); }
        for (String alias : List.of("actionType", "status", "reason", "reviewComment", "applyError")) { page.addScalar(alias, String.class); }
        for (String alias : List.of("requestedAt", "reviewedAt", "appliedAt")) { page.addScalar(alias, LocalDateTime.class); }
        page.addScalar("targetUsername", String.class);
        page.addScalar("requestedEndTime", LocalDateTime.class);
        page.addScalar("targetAssignmentId",Long.class);
        page.addScalar("targetAssignmentRevision",Long.class);
        page.addScalar("roleTenantId",Long.class);
        page.addScalar("roleLevel",String.class);
        page.addScalar("roleEnabled",Boolean.class);
        page.addScalar("roleCode",String.class);
        page.addScalar("roleName",String.class);
        page.addScalar("targetUserRecordId",Long.class);
        page.addScalar("createdAt",LocalDateTime.class);
        page.addScalar("updatedAt",LocalDateTime.class);
        page.addScalar("targetDisplayName",String.class);
        parameters.forEach(page::setParameter);
        return page;
    }

    private static PlatformRoleAssignmentRequest map(Object[] values) {
            // Typed scalar projection bypasses stale first-level request entities.
            var row = new PlatformRoleAssignmentRequest();
            row.setId((Long) values[0]); row.setTargetUserId((Long) values[1]); row.setRoleId((Long) values[2]);
            row.setRequestedBy((Long) values[3]); row.setReviewedBy((Long) values[4]);
            row.setActionType((String) values[5]); row.setStatus((String) values[6]); row.setReason((String) values[7]);
            row.setReviewComment((String) values[8]); row.setApplyError((String) values[9]);
            row.setRequestedAt((LocalDateTime) values[10]); row.setReviewedAt((LocalDateTime) values[11]); row.setAppliedAt((LocalDateTime) values[12]);
            row.setTargetUsername((String) values[13]);
            row.setRequestedEndTime((LocalDateTime) values[14]);
            row.setTargetAssignmentId((Long)values[15]);
            row.setTargetAssignmentRevision((Long)values[16]);
            row.setCreatedAt((LocalDateTime)values[23]);
            row.setUpdatedAt((LocalDateTime)values[24]);
            row.setTargetDisplayName((String)values[25]);
            return row;
    }

    private static OptimisticLockingFailureException changed() {
        return new OptimisticLockingFailureException("Role approval page changed while locking selected rows; query again");
    }
}
