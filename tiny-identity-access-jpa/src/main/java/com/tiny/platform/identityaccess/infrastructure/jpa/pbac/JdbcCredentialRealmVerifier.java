package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.Clock;
import java.util.Objects;
import java.util.function.BiPredicate;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

/** Actual target password verification with immutable selected material generation. Secret values never escape. */
public final class JdbcCredentialRealmVerifier implements CredentialRealmVerifier {
    private final JdbcTemplate jdbc;private final TransactionTemplate transaction;private final Clock clock;private final java.time.ZoneId zone;
    private final BiPredicate<CharSequence,String> passwordMatches;private final int maxAttempts;private final java.time.Duration lockDuration;
    public JdbcCredentialRealmVerifier(DataSource source,Clock clock,java.time.ZoneId zone,BiPredicate<CharSequence,String> passwordMatches,int maxAttempts,java.time.Duration lockDuration) {
        this.maxAttempts=maxAttempts;this.lockDuration=Objects.requireNonNull(lockDuration);if(maxAttempts<=0||lockDuration.isZero()||lockDuration.isNegative())throw new IllegalArgumentException("Explicit password throttle boundaries required");
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.passwordMatches=Objects.requireNonNull(passwordMatches);
        transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public CredentialRealmProof verifyPassword(long subjectId,ActiveScopeCredentialAcceptance.Target target,String password) {
        var original=VerifiedCredentialContext.current();
        if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=subjectId)throw denied();
        return verify(subjectId,target,password,original.authorityUntil(),original);
    }
    @Override public CredentialRealmProof verifyFreshPassword(long subjectId,ActiveScopeCredentialAcceptance.Target target,String password,java.time.Instant authenticationUntil){
        if(VerifiedCredentialContext.current()!=null)throw denied();
        return verify(subjectId,target,password,Objects.requireNonNull(authenticationUntil),null);
    }
    private CredentialRealmProof verify(long subjectId,ActiveScopeCredentialAcceptance.Target target,String password,java.time.Instant deadline,VerifiedCredentialContext.Snapshot original) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Verifier must own its transaction");
        if(subjectId<=0||password==null||password.isEmpty()||password.length()>1024)throw denied();
        Objects.requireNonNull(target);if(!clock.instant().isBefore(deadline))throw denied();
        CredentialRealmProof accepted=transaction.execute(status->{
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw denied();}});
            // Original user and strong state are locked before material, consistent with native mutation order.
            var now=java.time.LocalDateTime.ofInstant(clock.instant(),zone);
            boolean targetTenantInactive = target.tenantId()!=null&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND enabled=TRUE AND BINARY lifecycle_status=BINARY 'ACTIVE' AND (expires_at IS NULL OR expires_at>?) FOR SHARE",Long.class,target.tenantId(),now).size()!=1;
            var users=jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND enabled=TRUE AND account_non_expired=TRUE AND account_non_locked=TRUE AND credentials_non_expired=TRUE FOR UPDATE",Long.class,subjectId);
            if(users.size()!=1)throw denied();
            if(original!=null)JdbcVerifiedCredentialFence.lock(jdbc,subjectId,original.tenantId(),original.scopeType(),original.scopeId(),clock,zone);
            if (targetTenantInactive) throw JdbcActiveScopeCredentialAcceptance.unavailable(original, target);
            if("PLATFORM".equals(target.scopeType())){if(!jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE",String.class,subjectId).equals(java.util.List.of("ACTIVE")))throw JdbcActiveScopeCredentialAcceptance.unavailable(original, target);}
            else if(jdbc.queryForList("SELECT id FROM tenant_user WHERE tenant_id=? AND user_id=? AND BINARY status=BINARY 'ACTIVE' AND joined_at<=? AND (left_at IS NULL OR left_at>?) FOR SHARE",Long.class,target.tenantId(),subjectId,now,now).size()!=1)throw JdbcActiveScopeCredentialAcceptance.unavailable(original, target);
            String nativeProfileKey="TENANT".equals(target.scopeType())?"TENANT:"+target.tenantId():"PLATFORM";
            if(jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",Long.class,subjectId,nativeProfileKey).size()!=1)throw JdbcActiveScopeCredentialAcceptance.unavailable(original, target);
            var strong=jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND "
                    +"((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR "
                    +"(scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",
                    (rs,n)->new Strong(rs.getString(1),rs.getLong(2),rs.getObject(3,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC)),
                    subjectId,target.scopeType(),target.tenantId()==null?0:target.tenantId(),target.scopeId()==null?0:target.scopeId());
            String key="TENANT".equals(target.scopeType())?"TENANT:"+target.tenantId():"PLATFORM";
            var candidates=jdbc.query("SELECT c.id,c.credential_generation,c.realm_type,c.realm_scope_id,c.realm_key,TRUE,"+
                    "JSON_UNQUOTE(JSON_EXTRACT(c.authentication_configuration,'$.password')) encoded "+
                    "FROM user_auth_credential c WHERE c.user_id=? AND BINARY c.authentication_provider=BINARY 'LOCAL' "+
                    "AND BINARY c.authentication_type=BINARY 'PASSWORD' AND c.realm_key='GLOBAL' "+
                    "AND (c.expires_at IS NULL OR c.expires_at>?) FOR UPDATE",
                    (rs,n)->new Material(rs.getLong(1),rs.getLong(2),rs.getString(3),(Long)rs.getObject(4),rs.getString(5),rs.getBoolean(6),rs.getString(7)),subjectId,java.time.LocalDateTime.ofInstant(clock.instant(),zone));
            if(candidates.size()!=1)throw denied();var row=candidates.getFirst();
            if(row.encoded()==null)throw denied();
            var attempt=jdbc.queryForMap("SELECT JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.nativePasswordFailedAttempts')) attempts,JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.nativePasswordLastFailedAt')) lastFailure,JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.nativePasswordLockedUntil')) lockedUntil FROM user_auth_credential WHERE id=? AND credential_generation=? FOR UPDATE",row.id(),row.generation());
            java.time.Instant current=clock.instant();java.time.Instant locked=parseInstant(attempt.get("lockedUntil")),lastFailed=parseInstant(attempt.get("lastFailure"));
            if(locked!=null&&current.isBefore(locked))return null;
            if(!passwordMatches.test(password,row.encoded())){int prior=parseAttempts(attempt.get("attempts"));int count=lastFailed==null||!current.isBefore(lastFailed.plus(lockDuration))?1:Math.addExact(prior,1);java.time.Instant nextLock=count>=maxAttempts?current.plus(lockDuration):null;
                if(jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_SET(authentication_configuration,'$.nativePasswordFailedAttempts',?,'$.nativePasswordLastFailedAt',?,'$.nativePasswordLockedUntil',?),updated_at=CURRENT_TIMESTAMP WHERE id=? AND credential_generation=?",count,current.toString(),nextLock==null?null:nextLock.toString(),row.id(),row.generation())!=1)throw denied();return null;}
            // First acceptance is explicit and rolls back on any failed verification. It never renews an existing state.
            if(original==null)jdbc.update("INSERT IGNORE INTO user_token_security_state(user_id,tenant_id,scope_type,scope_id,token_version,token_not_before,reason,created_by,updated_by) VALUES(?,NULL,'GLOBAL',NULL,1,'1970-01-01 00:00:00','verified_login_initialization',?,?)",subjectId,subjectId,subjectId);
            jdbc.update("INSERT IGNORE INTO user_token_security_state(user_id,tenant_id,scope_type,scope_id,token_version,token_not_before,reason,created_by,updated_by) VALUES(?,?,?,?,1,'1970-01-01 00:00:00','verified_target_initialization',?,?)",subjectId,target.tenantId(),target.scopeType(),target.scopeId(),subjectId,subjectId);
            strong=jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",(rs,n)->new Strong(rs.getString(1),rs.getLong(2),rs.getObject(3,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC)),subjectId,target.scopeType(),target.tenantId()==null?0:target.tenantId(),target.scopeId()==null?0:target.scopeId());
            if(strong.size()!=2)throw denied();
            var global=strong.stream().filter(r->"GLOBAL".equals(r.scope())).findFirst().orElseThrow();
            var scoped=strong.stream().filter(r->target.scopeType().equals(r.scope())).findFirst().orElseThrow();
            var verifiedAt = clock.instant();
            if (verifiedAt.isBefore(global.cutoff())) throw denied();
            if (verifiedAt.isBefore(scoped.cutoff())) throw JdbcActiveScopeCredentialAcceptance.unavailable(original, target);
            var origin=new CredentialRealmProof.VerificationOrigin(Long.toString(global.version()),global.cutoff(),target.scopeType(),target.tenantId(),target.scopeId(),Long.toString(scoped.version()),scoped.cutoff());

            var proof=new CredentialRealmProof(subjectId,row.id(),row.generation(),new CredentialRealmProof.Realm(CredentialRealmProof.Kind.valueOf(row.type()),row.scopeId()),"FACTOR_PASSWORD",verifiedAt,origin);
            // Selected policy/generation is checked under the same transaction, not looked up after verification.
            JdbcCredentialRealmProofFence.lock(jdbc,subjectId,target,java.util.List.of(proof),clock,zone,deadline);
            jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_REMOVE(authentication_configuration,'$.nativePasswordFailedAttempts','$.nativePasswordLastFailedAt','$.nativePasswordLockedUntil'),last_verified_at=? WHERE id=? AND credential_generation=?",java.time.LocalDateTime.ofInstant(proof.verifiedAt(),zone),row.id(),row.generation());
            return proof;
        });
        if (accepted == null) {
            if (original != null) throw new ActiveScopeCredentialAcceptance.TargetVerificationFailed();
            throw denied();
        }
        return accepted;
    }
    private static int parseAttempts(Object value){if(value==null)return 0;try{int count=Integer.parseInt(value.toString());if(count<0)throw denied();return count;}catch(NumberFormatException failure){throw denied();}}
    private static java.time.Instant parseInstant(Object value){if(value==null||"null".equals(value))return null;try{return java.time.Instant.parse(value.toString());}catch(java.time.format.DateTimeParseException failure){throw denied();}}
    private static VerifiedCredentialContext.Rejected denied(){return new VerifiedCredentialContext.Rejected("Target credential reauthentication required");}
    private record Strong(String scope,long version,java.time.Instant cutoff){}
    private record Material(long id,long generation,String type,Long scopeId,String key,boolean enabled,String encoded){@Override public String toString(){return "Material[REDACTED]";}}
}
