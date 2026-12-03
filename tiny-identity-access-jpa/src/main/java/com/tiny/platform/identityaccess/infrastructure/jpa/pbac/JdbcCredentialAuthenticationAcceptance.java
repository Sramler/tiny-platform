package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

/** Admission preserves counters captured by actual verification; it never adopts an unproven current version. */
public final class JdbcCredentialAuthenticationAcceptance implements CredentialAuthenticationAcceptance {
    private final JdbcTemplate jdbc;private final TransactionTemplate transaction;private final Clock clock;private final ZoneId zone;
    public JdbcCredentialAuthenticationAcceptance(DataSource source,Clock clock,ZoneId zone){
        this.jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);
        transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);
    }
    @Override public VerifiedCredentialContext.Snapshot acceptFresh(List<CredentialRealmProof> factors,ActiveScopeCredentialAcceptance.Target target,Instant authenticationUntil){
        requireOwnedEntry();Objects.requireNonNull(target);Objects.requireNonNull(authenticationUntil);
        var original=List.copyOf(factors);if(original.isEmpty()||original.size()>5||!clock.instant().isBefore(authenticationUntil))throw rejected();
        long actor=original.getFirst().subjectId();
        if(original.stream().anyMatch(p->p.subjectId()!=actor))throw rejected();
        return transaction.execute(status->{
            requireActive(actor,target);
            var states=jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND "
                    +"((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",
                    (rs,n)->new State(rs.getString(1),rs.getLong(2),rs.getObject(3,LocalDateTime.class)),actor,target.scopeType(),target.tenantId()==null?0:target.tenantId(),target.scopeId()==null?0:target.scopeId());
            if(states.size()!=2)throw rejected();
            var global=states.stream().filter(s->"GLOBAL".equals(s.scope())).findFirst().orElseThrow();
            var scoped=states.stream().filter(s->target.scopeType().equals(s.scope())).findFirst().orElseThrow();
            Instant until=JdbcCredentialRealmProofFence.lock(jdbc,actor,target,original,clock,zone,authenticationUntil);
            var state=TokenSecurityStates.effective(actor,target.tenantId(),target.scopeType(),target.scopeId(),global.version(),scoped.version(),global.cutoff(),scoped.cutoff());
            var snapshot=new VerifiedCredentialContext.Snapshot(actor,target.tenantId(),target.scopeType(),target.scopeId(),state.tokenSecurityVersion(),state.tokenNotBefore().toInstant(ZoneOffset.UTC),until,until,original,VerifiedCredentialContext.Kind.REQUEST);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw rejected();}});
            return snapshot;
        });
    }
    @Override public Instant validateOriginal(List<CredentialRealmProof> factors,VerifiedCredentialContext.Snapshot original){
        requireOwnedEntry();Objects.requireNonNull(original);
        if(original.kind()!=VerifiedCredentialContext.Kind.REQUEST||!original.originalFactors().equals(List.copyOf(factors)))throw rejected();
        return transaction.execute(status -> lockOriginalWithinTransaction(original));
    }
    @Override public Instant validateRefresh(VerifiedCredentialContext.Snapshot original,Instant grantUntil){
        requireOwnedEntry();Objects.requireNonNull(original);Objects.requireNonNull(grantUntil);
        if(original.kind()!=VerifiedCredentialContext.Kind.REQUEST||!clock.instant().isBefore(grantUntil))throw rejected();
        // The caller must supply the server-persisted original grant boundary, never a client timestamp or rotated token's later expiry.
        var delegated=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),grantUntil,original.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION);
        return transaction.execute(status->{
            var target=new ActiveScopeCredentialAcceptance.Target(original.scopeType(),original.tenantId(),original.scopeId());requireActive(original.subjectId(),target);
            try(var ignored=VerifiedCredentialContext.bind(delegated)){return JdbcVerifiedCredentialFence.lock(jdbc,original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),clock,zone);}
        });
    }
    @Override public Instant lockOriginalWithinTransaction(VerifiedCredentialContext.Snapshot admitted){
        Objects.requireNonNull(admitted);
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive())throw new IllegalStateException("Original credential fence requires owning transaction");
        var target=new ActiveScopeCredentialAcceptance.Target(admitted.scopeType(),admitted.tenantId(),admitted.scopeId());
        requireActive(admitted.subjectId(),target,false);
        try(var ignored=VerifiedCredentialContext.bind(admitted)){
            return JdbcVerifiedCredentialFence.lock(jdbc,admitted.subjectId(),admitted.tenantId(),admitted.scopeType(),admitted.scopeId(),clock,zone);
        }
    }
    private void requireActive(long actor,ActiveScopeCredentialAcceptance.Target target){
        requireActive(actor,target,true);
    }
    private void requireActive(long actor,ActiveScopeCredentialAcceptance.Target target,boolean exclusive){
        var now=LocalDateTime.ofInstant(clock.instant(),zone);
        if(target.tenantId()!=null&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND enabled=TRUE AND BINARY lifecycle_status=BINARY 'ACTIVE' AND (expires_at IS NULL OR expires_at>?) FOR SHARE",Long.class,target.tenantId(),now).size()!=1)throw rejected();
        // Rechecking an existing proof does not mutate identity. A shared lock still
        // blocks disable/delete until commit without upgrading a source-fence lock.
        JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc,actor,exclusive);
        String profileKey="TENANT".equals(target.scopeType())?"TENANT:"+target.tenantId():"PLATFORM";
        if(jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",Long.class,actor,profileKey).size()!=1)throw rejected();
        if("PLATFORM".equals(target.scopeType())){if(!jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE",String.class,actor).equals(List.of("ACTIVE")))throw rejected();}
        else if(jdbc.queryForList("SELECT id FROM tenant_user WHERE tenant_id=? AND user_id=? AND BINARY status=BINARY 'ACTIVE' AND joined_at<=? AND (left_at IS NULL OR left_at>?) FOR SHARE",Long.class,target.tenantId(),actor,now,now).size()!=1)throw rejected();
    }
    private static void requireOwnedEntry(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Credential admission must own its transaction");}
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original verified credential or current native admission is invalid");}
    private record State(String scope,long version,LocalDateTime cutoff){}
}
