package com.tiny.platform.accesscontrol.spring.publication;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.*;

/** An additional restriction on recovered governance sources; never grants publication authority. */
final class PolicyRecoveryPublicationFence {
    private PolicyRecoveryPublicationFence() {}
    static void check(JdbcTemplate jdbc, Set<Long> roles, long epoch, String digest, Clock clock) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Publication transaction required");
        for(long role:roles) {
            var receipts=jdbc.queryForList("SELECT base_epoch,candidate_sha256,expires_at FROM pbac_policy_governance_recovery_receipt WHERE JSON_CONTAINS(JSON_EXTRACT(result_document,'$.entries[*].roleId'),CAST(? AS JSON)) FOR SHARE",Long.toString(role));
            for(var receipt:receipts) {
                Object value=receipt.get("expires_at");
                Instant deadline=value instanceof LocalDateTime local?local.toInstant(ZoneOffset.UTC):((java.sql.Timestamp)value).toLocalDateTime().toInstant(ZoneOffset.UTC);
                requireCandidate(epoch,digest,clock.instant(),((Number)receipt.get("base_epoch")).longValue(),(String)receipt.get("candidate_sha256"),deadline);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw new AccessDeniedException("Recovered governance qualification expired");}});
            }
        }
    }
    static void requireCandidate(long epoch,String digest,Instant now,long approvedEpoch,String approvedDigest,Instant expiresAt) {
        if(epoch!=approvedEpoch || !Objects.equals(digest,approvedDigest) || !now.isBefore(expiresAt))
            throw new AccessDeniedException("Recovered governance qualification is limited to its reviewed candidate");
    }
}
