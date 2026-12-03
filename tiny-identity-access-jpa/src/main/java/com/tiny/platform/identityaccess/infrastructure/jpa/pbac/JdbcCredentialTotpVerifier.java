package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.*;
import java.util.*;
import java.util.function.BiPredicate;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;

/** Failure state is updated while locking the actual original realm material; failures commit without minting proof. */
public final class JdbcCredentialTotpVerifier implements CredentialTotpVerifier {
    private static final String FAILED="totpFailedAttempts",LAST="totpLastFailedAt",LOCKED="totpLockedUntil";
    private record Material(long id,long generation,String realm,String type,Long scope,Instant expiry,Map<String,Object> config){@Override public String toString(){return "Material[REDACTED]";}}
    private record Result(CredentialRealmProof proof,boolean denied){}
    private record Strong(String type,String version,Instant cutoff){}
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final Clock clock;private final ZoneId zone;
    private final BiPredicate<String,String> verify;private final int maxAttempts;private final Duration failureWindow,lockDuration;
    private final ObjectMapper mapper=new ObjectMapper();
    public JdbcCredentialTotpVerifier(DataSource source,Clock clock,ZoneId zone,BiPredicate<String,String> verify,int maxAttempts,Duration failureWindow,Duration lockDuration){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.verify=Objects.requireNonNull(verify);
        if(maxAttempts<=0||failureWindow.isNegative()||failureWindow.isZero()||lockDuration.isNegative()||lockDuration.isZero())throw new IllegalArgumentException("Explicit finite throttle required");this.maxAttempts=maxAttempts;this.failureWindow=failureWindow;this.lockDuration=lockDuration;
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
    }
    @Override public CredentialRealmProof verify(CredentialRealmProof password,ActiveScopeCredentialAcceptance.Target target,String code,Instant until){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("TOTP verifier must own its transaction");
        Objects.requireNonNull(password);Objects.requireNonNull(target);Objects.requireNonNull(until);
        if(!password.factorAuthority().equals("FACTOR_PASSWORD")||code==null||!code.matches("[0-9]{6}")||!clock.instant().isBefore(until))throw denied();
        var result=tx.execute(status->{
            long user=password.subjectId();Instant now=clock.instant();LocalDateTime local=LocalDateTime.ofInstant(now,zone);String key=target.tenantId()==null?"PLATFORM":"TENANT:"+target.tenantId();
            if(target.tenantId()!=null&&jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND enabled=TRUE AND lifecycle_status='ACTIVE' AND (expires_at IS NULL OR expires_at>?) FOR SHARE",Long.class,target.tenantId(),local).size()!=1)throw denied();
            if(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND enabled=TRUE AND account_non_expired=TRUE AND account_non_locked=TRUE AND credentials_non_expired=TRUE FOR UPDATE",Long.class,user).size()!=1)throw denied();
            var request=VerifiedCredentialContext.current();if(request!=null){if(request.kind()!=VerifiedCredentialContext.Kind.REQUEST||request.subjectId()!=user)throw denied();JdbcVerifiedCredentialFence.lock(jdbc,user,request.tenantId(),request.scopeType(),request.scopeId(),clock,zone);}
            if(target.tenantId()==null){if(!jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE",String.class,user).equals(List.of("ACTIVE")))throw denied();}
            else if(jdbc.queryForList("SELECT id FROM tenant_user WHERE user_id=? AND tenant_id=? AND status='ACTIVE' AND joined_at<=? AND (left_at IS NULL OR left_at>?) FOR SHARE",Long.class,user,target.tenantId(),local,local).size()!=1)throw denied();
            if(jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND scope_key=? FOR SHARE",Long.class,user,key).size()!=1)throw denied();
            // Validates original password's locked global/scope counters before any TOTP material read. No latest-state adoption.
            JdbcCredentialRealmProofFence.lock(jdbc,user,target,List.of(password),clock,zone,until);
            var materials=jdbc.query("SELECT id,credential_generation,realm_key,realm_type,realm_scope_id,expires_at,authentication_configuration FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type='TOTP' AND realm_key='GLOBAL' ORDER BY id FOR UPDATE",(rs,n)->{var expiry=rs.getObject(6,java.time.LocalDateTime.class);return new Material(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),(Long)rs.getObject(5),expiry==null?null:expiry.atZone(zone).toInstant(),mapper.readValue(rs.getString(7),new TypeReference<Map<String,Object>>(){}));},user);
            var candidates=materials;
            if(candidates.size()!=1)throw denied();var material=candidates.getFirst();
            if(material.expiry()!=null&&!now.isBefore(material.expiry()))throw denied();
            var config=new HashMap<>(material.config());if(!Boolean.TRUE.equals(config.get("activated")))throw denied();Instant locked=timestamp(config.get(LOCKED));if(locked!=null&&now.isBefore(locked))return new Result(null,true);
            Instant last=timestamp(config.get(LAST));int attempts=attempts(config.get(FAILED));if(last==null||!now.isBefore(last.plus(failureWindow))||locked!=null&&!now.isBefore(locked))attempts=0;
            Object primary=config.get("secretKey"),alternative=config.get("secret");if(primary!=null&&alternative!=null&&!primary.equals(alternative))throw denied();Object secret=primary==null?alternative:primary;if(!(secret instanceof String secretValue)||secretValue.isBlank())throw denied();
            boolean accepted=verify.test(secretValue,code);
            if(!accepted){int failures=Math.addExact(attempts,1);config.put(FAILED,failures);config.put(LAST,LocalDateTime.ofInstant(now,zone).toString());if(failures>=maxAttempts)config.put(LOCKED,LocalDateTime.ofInstant(now.plus(lockDuration),zone).toString());else config.remove(LOCKED);save(material,config,null);return new Result(null,true);}
            config.remove(FAILED);config.remove(LAST);config.remove(LOCKED);
            // A newly actually verified TOTP captures the held target state, while the password retains its own original origin.
            var states=jdbc.query("SELECT scope_type,CAST(token_version AS CHAR),token_not_before FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",(rs,n)->new Strong(rs.getString(1),rs.getString(2),rs.getObject(3,LocalDateTime.class).toInstant(ZoneOffset.UTC)),user,target.scopeType(),target.tenantId()==null?0:target.tenantId(),target.scopeId()==null?0:target.scopeId());
            if(states.size()!=2)throw denied();var global=states.stream().filter(v->"GLOBAL".equals(v.type())).findFirst().orElseThrow();var scoped=states.stream().filter(v->target.scopeType().equals(v.type())).findFirst().orElseThrow();
            var origin=new CredentialRealmProof.VerificationOrigin(global.version(),global.cutoff(),target.scopeType(),target.tenantId(),target.scopeId(),scoped.version(),scoped.cutoff());
            var proof=new CredentialRealmProof(user,material.id(),material.generation(),new CredentialRealmProof.Realm(CredentialRealmProof.Kind.valueOf(material.type()),material.scope()),"FACTOR_TOTP",now,origin);
            JdbcCredentialRealmProofFence.lock(jdbc,user,target,List.of(password,proof),clock,zone,until);save(material,config,local);return new Result(proof,false);
        });
        if(result==null||result.denied())throw denied();return result.proof();
    }
    private void save(Material row,Map<String,Object> config,LocalDateTime verified){if(jdbc.update("UPDATE user_auth_credential SET authentication_configuration=?,last_verified_at=COALESCE(?,last_verified_at),updated_at=CURRENT_TIMESTAMP WHERE id=? AND credential_generation=? AND realm_key=?",mapper.writeValueAsString(config),verified,row.id(),row.generation(),row.realm())!=1)throw denied();}
    private Instant timestamp(Object value){if(value==null)return null;if(!(value instanceof String text))throw denied();try{return LocalDateTime.parse(text).atZone(zone).toInstant();}catch(RuntimeException failure){throw denied();}}
    private static int attempts(Object value){if(value==null)return 0;if(value instanceof Number number&&number.longValue()>=0&&number.longValue()<=Integer.MAX_VALUE&&number.doubleValue()==number.longValue())return number.intValue();throw denied();}
    private static VerifiedCredentialContext.Rejected denied(){return new VerifiedCredentialContext.Rejected("Native TOTP authentication rejected");}
}
