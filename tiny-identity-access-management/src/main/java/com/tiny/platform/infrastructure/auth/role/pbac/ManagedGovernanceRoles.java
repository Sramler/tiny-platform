package com.tiny.platform.infrastructure.auth.role.pbac;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Receipt-owned human governance sources are writable only through the audited finite lifecycle. */
final class ManagedGovernanceRoles {
    private ManagedGovernanceRoles() {}
    static void rejectOrdinaryMutation(JdbcTemplate jdbc, long roleId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Governance ownership check requires the mutation transaction");
        }
        // Serializes against initial provisioning and the dedicated lifecycle, before a current receipt read.
        jdbc.queryForList("SELECT id FROM role WHERE id=? FOR UPDATE", Long.class, roleId);
        if (!jdbc.queryForList("SELECT command_id FROM pbac_role_reviewer_initialization "
            + "WHERE role_id=? LIMIT 1 FOR SHARE", String.class, roleId).isEmpty()) {
            throw new AccessDeniedException("Initial reviewer source is receipt-owned; ordinary mutation is forbidden");
        }
        if (!jdbc.queryForList("SELECT command_id FROM pbac_human_policy_governance_receipt "
            + "WHERE JSON_CONTAINS(JSON_EXTRACT(result_document,'$.entries[*].roleId'), CAST(? AS JSON)) "
            + "LIMIT 1 FOR SHARE", String.class, Long.toString(roleId)).isEmpty()) {
            throw new AccessDeniedException("Governance source requires its dedicated finite lifecycle command");
        }
    }
}
