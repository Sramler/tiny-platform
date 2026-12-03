package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Current original material identity and target-policy locks. Never reads or returns secret configuration. */
public final class JdbcCredentialRealmProofFence {
    private JdbcCredentialRealmProofFence() {}
    public static Instant lock(JdbcTemplate jdbc,long subject,ActiveScopeCredentialAcceptance.Target target,
            List<CredentialRealmProof> factors,Clock clock,ZoneId zone,Instant maximumUntil) {
        return lockInternal(jdbc,subject,target,factors,clock,zone,maximumUntil,false,null);
    }
    public static Instant lockTargetAdmission(JdbcTemplate jdbc,long subject,ActiveScopeCredentialAcceptance.Target target,
            List<CredentialRealmProof> factors,Clock clock,ZoneId zone,Instant maximumUntil){
        return lockInternal(jdbc,subject,target,factors,clock,zone,maximumUntil,true,null);
    }
    static Instant lockAdmitted(JdbcTemplate jdbc, VerifiedCredentialContext.Snapshot admitted, Clock clock, ZoneId zone) {
        var target = new ActiveScopeCredentialAcceptance.Target(admitted.scopeType(), admitted.tenantId(), admitted.scopeId());
        return lockInternal(jdbc, admitted.subjectId(), target, admitted.originalFactors(), clock, zone,
            admitted.authorityUntil(), false, admitted);
    }
    private static Instant lockInternal(JdbcTemplate jdbc,long subject,ActiveScopeCredentialAcceptance.Target target,
            List<CredentialRealmProof> factors,Clock clock,ZoneId zone,Instant maximumUntil,boolean targetAdmission,
            VerifiedCredentialContext.Snapshot admitted){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Credential provenance fence requires caller transaction");
        if(factors==null||factors.isEmpty()||factors.size()>5)throw rejected();
        Instant effectiveUntil=Objects.requireNonNull(maximumUntil);
        var names=new HashSet<String>();
        var sorted=factors.stream().sorted(Comparator.comparingLong(CredentialRealmProof::credentialId)).toList();
        String targetKey="TENANT".equals(target.scopeType())?"TENANT:"+target.tenantId():"PLATFORM";
        var now=LocalDateTime.ofInstant(clock.instant(),zone);
        // Strong-state rows precede credential rows everywhere. Versions, not timestamps alone, prevent ABA.
        var strong=jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND "
                +"((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR "
                +"(scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",
                (rs,n)->new Strong(rs.getString(1),rs.getLong(2),rs.getObject(3,LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                subject,target.scopeType(),target.tenantId()==null?0:target.tenantId(),target.scopeId()==null?0:target.scopeId());
        if(strong.size()!=2)throw rejected();
        var global=strong.stream().filter(row->"GLOBAL".equals(row.scope())).findFirst().orElseThrow();
        var scoped=strong.stream().filter(row->target.scopeType().equals(row.scope())).findFirst().orElseThrow();
        if (admitted != null) {
            var state = TokenSecurityStates.effective(subject, target.tenantId(), target.scopeType(), target.scopeId(),
                global.version(), scoped.version(), LocalDateTime.ofInstant(global.cutoff(), ZoneOffset.UTC),
                LocalDateTime.ofInstant(scoped.cutoff(), ZoneOffset.UTC));
            if (!state.tokenSecurityVersion().equals(admitted.tokenSecurityVersion())
                    || !state.tokenNotBefore().toInstant(ZoneOffset.UTC).equals(admitted.tokenNotBefore())) {
                throw new VerifiedCredentialContext.Rejected("Authenticated strong token state revoked before business transaction");
            }
        }
        for(var proof:sorted){
            var origin=proof.verificationOrigin();
            if(!origin.globalVersion().equals(Long.toString(global.version()))||!origin.globalNotBefore().equals(global.cutoff()))throw rejected();
            boolean exact=origin.scopeType().equals(target.scopeType())&&Objects.equals(origin.tenantId(),target.tenantId())&&Objects.equals(origin.scopeId(),target.scopeId());
            if (exact) {
                if (!origin.scopeVersion().equals(Long.toString(scoped.version())) || !origin.scopeNotBefore().equals(scoped.cutoff()))
                    throw targetFailure(targetAdmission, target, proof);
            } else if (proof.realm().kind() != CredentialRealmProof.Kind.GLOBAL || !proof.verifiedAt().isAfter(scoped.cutoff())) {
                throw targetFailure(targetAdmission, target, proof);
            }
        }
        for(var proof:sorted) {
            if(proof.subjectId()!=subject||proof.verifiedAt().isAfter(clock.instant())||!names.add(proof.factorAuthority()))throw rejected();
            var rows=jdbc.query("SELECT user_id,credential_generation,realm_key,authentication_provider,authentication_type,expires_at,CASE WHEN JSON_TYPE(JSON_EXTRACT(authentication_configuration,'$.activated'))='BOOLEAN' THEN JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.activated')) ELSE NULL END "
                    +"FROM user_auth_credential WHERE id=? FOR SHARE",(rs,n)->new Material(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getObject(6,LocalDateTime.class),rs.getString(7)),proof.credentialId());
            if(rows.size()!=1)throw rejected();var row=rows.getFirst();
            if(row.subject()!=subject||row.generation()!=proof.credentialGeneration()||!row.realm().equals(proof.realm().key())||row.expires()!=null&&!row.expires().isAfter(now))throw rejected();
            if(row.expires()!=null){Instant expires=row.expires().atZone(zone).toInstant();if(expires.isBefore(effectiveUntil))effectiveUntil=expires;}
            if(!("FACTOR_"+row.type()).equals(proof.factorAuthority())||"TOTP".equals(row.type())&&!"true".equals(row.activated()))throw rejected();
            if(!"GLOBAL".equals(row.realm())&&!targetKey.equals(row.realm()))throw targetFailure(targetAdmission,target,proof);
            if("TOTP".equals(row.type())||"PASSWORD".equals(row.type())){if(!"GLOBAL".equals(row.realm()))throw rejected();continue;}
            var policies=jdbc.queryForList("SELECT id FROM user_auth_scope_policy WHERE credential_id=? AND BINARY scope_key=BINARY ? AND is_method_enabled=TRUE FOR SHARE",Long.class,proof.credentialId(),targetKey);
            if(policies.size()!=1)throw targetFailure(targetAdmission,target,proof);
            // GLOBAL policy does not override an explicitly configured exact-realm method, including a disabled one.
            if("GLOBAL".equals(row.realm())) {
                var exact=jdbc.queryForList("SELECT id FROM user_auth_credential WHERE user_id=? AND BINARY authentication_provider=BINARY ? "
                        +"AND BINARY authentication_type=BINARY ? AND BINARY realm_key=BINARY ? FOR SHARE",Long.class,subject,row.provider(),row.type(),targetKey);
                if(!exact.isEmpty())throw targetFailure(targetAdmission,target,proof);
            }
        }
        return effectiveUntil;
    }
    private static RuntimeException targetFailure(boolean targetAdmission, ActiveScopeCredentialAcceptance.Target target, CredentialRealmProof proof) {
        if (!targetAdmission) return rejected();
        // The target prompt verifies a password. Retrying it cannot refresh a different factor.
        if ("FACTOR_PASSWORD".equals(proof.factorAuthority())) return new ActiveScopeCredentialAcceptance.TargetReauthenticationRequired(target);
        return new ActiveScopeCredentialAcceptance.TargetUnavailable();
    }
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original credential provenance or target policy revoked");}
    private record Strong(String scope,long version,Instant cutoff){}
    private record Material(long subject,long generation,String realm,String provider,String type,LocalDateTime expires,String activated){}
}
