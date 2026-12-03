package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Clock;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lock both existing strong-state rows in the caller's business transaction, then compare admitted evidence. */
final class JdbcVerifiedCredentialFence {
    private JdbcVerifiedCredentialFence() {}
    /** Same account-state boundary for fresh authentication and explicit scope switching. */
    static void lockActiveIdentity(JdbcTemplate jdbc, long actor) {
        lockActiveIdentity(jdbc,actor,true);
    }
    static void lockActiveIdentity(JdbcTemplate jdbc, long actor, boolean exclusive) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Account verification requires owning transaction");
        if (jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND enabled=TRUE AND account_non_expired=TRUE AND account_non_locked=TRUE AND credentials_non_expired=TRUE "+(exclusive?"FOR UPDATE":"FOR SHARE"), Long.class, actor).size() != 1)
            throw new VerifiedCredentialContext.Rejected("Current identity is not active");
    }
    static java.time.Instant lock(JdbcTemplate jdbc,long actor,Long tenant,String scope,Long scopeId,Clock clock,java.time.ZoneId zone) {
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Credential fence requires actual owning transaction");
        var observed=Objects.requireNonNull(clock).instant();
        var admitted=VerifiedCredentialContext.current();
        if(admitted==null || admitted.subjectId()!=actor || !Objects.equals(admitted.tenantId(),tenant)
                || !observed.isBefore(admitted.authorityUntil())
                || !scope.equals(admitted.scopeType()) || !Objects.equals(admitted.scopeId(),scopeId))
            throw new VerifiedCredentialContext.Rejected("Verified credential snapshot missing or scope mismatch");
        var effectiveUntil = JdbcCredentialRealmProofFence.lockAdmitted(jdbc, admitted, clock, zone);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                var now=clock.instant();
                if(now.isBefore(observed)||!now.isBefore(effectiveUntil))
                    throw new VerifiedCredentialContext.Rejected("Original authority lifetime expired before business commit");
            }
        });
        return effectiveUntil;
    }
}
