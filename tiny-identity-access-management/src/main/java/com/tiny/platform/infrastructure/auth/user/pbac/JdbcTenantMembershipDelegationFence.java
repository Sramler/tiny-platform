package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader.GrantView;
import com.tiny.platform.identityaccess.domain.membership.TenantMembershipDelegation;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Adds a receipt boundary to existing role and object checks for dedicated operators. */
final class JdbcTenantMembershipDelegationFence {
    private final JdbcTemplate jdbc;

    JdbcTenantMembershipDelegationFence(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    Instant deadline(long tenant, long operator, long target, String verb, Instant now,
            List<GrantView> grants, Instant sourceDeadline) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Membership delegation requires the owning transaction");
        }
        var receipts = jdbc.query("""
            SELECT * FROM tenant_membership_delegation_receipt WHERE operator_id=? FOR SHARE
            """, (row, index) -> new TenantMembershipDelegation(
                new TenantMembershipDelegation.Intent(row.getLong("tenant_id"), row.getLong("operator_id"),
                        row.getLong("target_user_id"), row.getObject("expires_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                row.getLong("proposer_id"), row.getLong("approver_id"), UUID.fromString(row.getString("receipt_id")),
                row.getObject("approved_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getLong("operator_membership_id"), row.getLong("assignment_id"), row.getLong("assignment_generation")),
            operator);
        if (receipts.isEmpty()) return sourceDeadline;
        var receipt = receipts.getFirst();
        var action = switch (verb) {
            case "join" -> TenantMembershipDelegation.Action.JOIN;
            case "remove" -> TenantMembershipDelegation.Action.REMOVE;
            default -> throw denied();
        };
        if (!receipt.permits(tenant, operator, target, action, now)
                || grants.stream().noneMatch(grant -> grant.assignmentId() == receipt.assignmentId()
                    && grant.membershipId() == receipt.operatorMembershipId())) {
            throw denied();
        }
        if (!jdbc.queryForList("SELECT receipt_id FROM tenant_membership_delegation_revocation WHERE receipt_id=? FOR SHARE",
                String.class, receipt.receiptId().toString()).isEmpty()
                || !jdbc.queryForList("""
                    SELECT generation FROM pbac_authorization_source_revision
                    WHERE source_kind='ASSIGNMENT' AND source_id=? FOR SHARE
                    """, Long.class, receipt.assignmentId()).equals(List.of(receipt.assignmentGeneration()))) {
            throw denied();
        }
        return receipt.intent().expiresAt().isBefore(sourceDeadline) ? receipt.intent().expiresAt() : sourceDeadline;
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Current exact tenant membership delegation required");
    }
}
