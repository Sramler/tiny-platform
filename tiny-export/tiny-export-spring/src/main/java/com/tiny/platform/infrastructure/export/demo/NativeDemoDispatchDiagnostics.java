package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Technical observations only; never changes business state, original delegation, or physical ownership. */
final class NativeDemoDispatchDiagnostics {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId zone;
    NativeDemoDispatchDiagnostics(DataSource source, PlatformTransactionManager manager, Clock clock, ZoneId zone) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.clock=clock;this.zone=zone;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(5);
    }
    <T>T attempt(UUID id,Set<String> expectedStates,UUID owner,long epoch,java.util.function.Supplier<T> operation) {
        return attempt(id,expectedStates,owner,epoch,operation,false);
    }
    <T>T attemptCleanup(UUID id,Set<String> expectedStates,UUID owner,long epoch,java.util.function.Supplier<T> operation) {
        return attempt(id,expectedStates,owner,epoch,operation,true);
    }
    private <T>T attempt(UUID id,Set<String> expectedStates,UUID owner,long epoch,java.util.function.Supplier<T> operation,boolean cleanup) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Phase must own transaction");
        var rows=jdbc.queryForList("SELECT * FROM native_demo_usage_generation WHERE id=?",id.toString());
        if(rows.size()!=1)throw new IllegalStateException("Exact generation phase required");
        var observed=rows.getFirst();
        if(!expectedStates.contains(Objects.toString(observed.get("status"))) || !Objects.equals(owner==null?null:owner.toString(),Objects.toString(observed.get("lease_owner"),null)) || ((Number)observed.get("lease_token")).longValue()!=epoch)throw new IllegalStateException("Stale physical phase observation");
        String prefix=cleanup?"cleanup":"dispatch";
        if(!Set.of("READY","RETRY").contains(observed.get(prefix+"_state")))throw new AccessDeniedException("Generation phase blocked");
        Object retryValue = observed.get(prefix + "_next_at");
        LocalDateTime retryAt = switch (retryValue) {
            case null -> null;
            case LocalDateTime value -> value;
            case java.sql.Timestamp value -> value.toLocalDateTime();
            default -> throw new IllegalStateException("Unsupported generation retry timestamp");
        };
        if (retryAt != null && LocalDateTime.ofInstant(clock.instant(), zone).isBefore(retryAt)) {
            throw new IllegalStateException("Generation retry is not due");
        }
        try{return operation.get();}catch(RuntimeException failure){if(cleanup)failedCleanup(observed,failure);else failed(observed,failure);throw failure;}
    }
    static String candidate(){return "dispatch_state IN ('READY','RETRY') AND (dispatch_next_at IS NULL OR dispatch_next_at<=?)";}
    static String cleanupCandidate(){return "cleanup_state IN ('READY','RETRY') AND (cleanup_next_at IS NULL OR cleanup_next_at<=?)";}
    static boolean denied(Throwable failure) {
        return denialReason(failure, null) != null;
    }
    static RuntimeException checkpointFailure(RuntimeException failure, UUID childId) {
        // The worker has the exact derived delegation here. The diagnostic row stores its parent.
        if (denialReason(failure, childId.toString()) != null) {
            return new AccessDeniedException("Original checkpoint delegation rejected", failure);
        }
        return failure;
    }
    static String denialReason(Throwable failure, String originalDelegationId) {
        Set<Throwable> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        String reason = null;
        for(Throwable next=failure;next!=null&&seen.add(next);next=next.getCause()) {
            if(next instanceof org.springframework.dao.DataAccessException || next instanceof TransactionException || next instanceof java.sql.SQLException)return null;
            if (next instanceof DelegationAuthority.OriginalDelegationExpired expired
                    && expired.delegationId().toString().equals(originalDelegationId)) {
                reason = "ORIGINAL_DELEGATION_EXPIRED";
            } else if (next instanceof DelegationAuthority.OriginalDelegationUnavailable unavailable
                    && unavailable.delegationId().toString().equals(originalDelegationId)) {
                reason = "ORIGINAL_DELEGATION_" + unavailable.reason().name();
            } else if (reason == null && (next instanceof AccessDeniedException
                    || next instanceof com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected
                    || next instanceof com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected)) {
                reason = "ORIGINAL_AUTHORIZATION_REJECTED";
            }
        }
        return reason;
    }
    static long delay(long failures){return Math.min(300,1L<<Math.min(9,Math.max(1,failures+1)));}
    int failed(Map<String,Object> observed, RuntimeException failure) {
        return failed(observed,failure,false);
    }
    int failedCleanup(Map<String,Object> observed, RuntimeException failure) {
        return failed(observed,failure,true);
    }
    private int failed(Map<String,Object> observed, RuntimeException failure, boolean cleanup) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Diagnostic must follow business rollback");
        String prefix=cleanup?"cleanup":"dispatch";
        String reason = denialReason(failure, cleanup ? null : Objects.toString(observed.get("delegation_id"), null));
        boolean blocked = reason != null;
        long attempts=((Number)observed.get(prefix+"_attempts")).longValue();
        var now=LocalDateTime.ofInstant(clock.instant(),zone);
        String sql="UPDATE native_demo_usage_generation SET dispatch_state=?,dispatch_reason=?,dispatch_revision=dispatch_revision+1,dispatch_attempts=LEAST(dispatch_attempts+1,1000000),dispatch_next_at=?,dispatch_last_failure_at=? WHERE id=? AND scope_type=? AND scope_id <=> ? AND subject_id=? AND command_id=? AND delegation_id <=> ? AND input_hash=? AND definition_hash=? AND revision=? AND status=? AND lease_owner <=> ? AND lease_token=? AND dispatch_revision=? AND dispatch_state IN ('READY','RETRY')";
        if(cleanup)sql=sql.replace("dispatch_","cleanup_");
        String statement=sql;
        return tx.execute(status->jdbc.update(statement,
            blocked?"BLOCKED":"RETRY",blocked?(cleanup?"CLEANUP_AUTHORIZATION_REJECTED":reason):"TRANSIENT_EXECUTION_FAILURE",blocked?null:now.plusSeconds(delay(attempts)),now,
            observed.get("id"),observed.get("scope_type"),observed.get("scope_id"),observed.get("subject_id"),observed.get("command_id"),observed.get("delegation_id"),observed.get("input_hash"),observed.get("definition_hash"),observed.get("revision"),observed.get("status"),observed.get("lease_owner"),observed.get("lease_token"),observed.get(prefix+"_revision")));
    }
}
