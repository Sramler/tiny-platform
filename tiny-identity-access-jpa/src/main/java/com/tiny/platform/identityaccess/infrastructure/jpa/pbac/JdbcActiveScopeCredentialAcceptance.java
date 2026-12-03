package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.time.Clock;
import java.util.List;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Current locked membership and strong-state acceptance. The caller explicitly installs the returned stamp. */
public final class JdbcActiveScopeCredentialAcceptance implements ActiveScopeCredentialAcceptance {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    public JdbcActiveScopeCredentialAcceptance(DataSource source, Clock clock, ZoneId zone) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(source)); jdbc.setQueryTimeout(5);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
        this.clock = Objects.requireNonNull(clock); this.zone = Objects.requireNonNull(zone);
    }
    @Override public AcceptedScope accept(Target target,List<CredentialRealmProof> targetFactors) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Scope credential acceptance must own its transaction");
        Objects.requireNonNull(target);
        var original = VerifiedCredentialContext.current();
        if(targetFactors==null||targetFactors.isEmpty())throw rejected("Real target credential proof required");
        var passwords=targetFactors.stream().filter(proof->"FACTOR_PASSWORD".equals(proof.factorAuthority())).toList();
        if(passwords.size()!=1)throw rejected("One verified target password required");
        var passwordProof=passwords.getFirst();Instant verifiedPasswordIssuedAt=passwordProof.verifiedAt();
        if (original == null || original.kind() != VerifiedCredentialContext.Kind.REQUEST
                || verifiedPasswordIssuedAt == null || verifiedPasswordIssuedAt.isAfter(clock.instant())
                || verifiedPasswordIssuedAt.isBefore(original.tokenNotBefore()))
            throw rejected("Original request and verified password factor required");
        return transaction.execute(status -> {
            // Match tenant -> user -> strong-state ordering; cross-tenant targets lock tenant anchors in ID order.
            // The user write lock serializes first target-state acceptance without overlapping missing-row gap inserts.
            java.util.stream.Stream.of(original.tenantId(), target.tenantId()).filter(Objects::nonNull).distinct().sorted()
                    .forEach(id -> jdbc.queryForList("SELECT id FROM tenant WHERE id=? FOR SHARE", Long.class, id));
            JdbcVerifiedCredentialFence.lockActiveIdentity(jdbc, original.subjectId());
            Instant sourceUntil = JdbcVerifiedCredentialFence.lock(jdbc, original.subjectId(), original.tenantId(), original.scopeType(), original.scopeId(),clock,zone);
            var now = LocalDateTime.ofInstant(clock.instant(), zone);
            if ("PLATFORM".equals(target.scopeType())) {
                var profiles = jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE", String.class, original.subjectId());
                if (!profiles.equals(java.util.List.of("ACTIVE"))) throw unavailable(original, target);
            } else {
                var tenants = jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND enabled=TRUE AND BINARY lifecycle_status=BINARY 'ACTIVE' "
                        + "AND (expires_at IS NULL OR expires_at>?) FOR SHARE", Long.class, target.tenantId(), now);
                var members = jdbc.queryForList("SELECT id FROM tenant_user WHERE tenant_id=? AND user_id=? AND BINARY status=BINARY 'ACTIVE' "
                        + "AND joined_at<=? AND (left_at IS NULL OR left_at>?) ORDER BY id FOR SHARE", Long.class, target.tenantId(), original.subjectId(), now, now);
                if (tenants.size() != 1 || members.size() != 1) throw unavailable(original, target);
            }
            String profileKey="TENANT".equals(target.scopeType())?"TENANT:"+target.tenantId():"PLATFORM";
            if(jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",Long.class,original.subjectId(),profileKey).size()!=1)throw unavailable(original, target);
            // Explicit first acceptance may initialize only the target row; GLOBAL/original evidence must already exist.
            var existingTarget = jdbc.queryForList("SELECT id FROM user_token_security_state WHERE user_id=? AND scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=? FOR SHARE",
                    Long.class, original.subjectId(), target.scopeType(), target.tenantId()==null?0:target.tenantId(), target.scopeId()==null?0:target.scopeId());
            if(existingTarget.isEmpty()) jdbc.update("INSERT IGNORE INTO user_token_security_state(user_id,tenant_id,scope_type,scope_id,token_version,token_not_before,reason,created_by,updated_by) "
                    + "VALUES(?,?,?,?,1,'1970-01-01 00:00:00','explicit_scope_acceptance',?,?)", original.subjectId(), target.tenantId(), target.scopeType(), target.scopeId(), original.subjectId(), original.subjectId());
            var rows = jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND "
                    + "((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR "
                    + "(scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",
                    (rs,n) -> new Row(rs.getString(1),rs.getLong(2),rs.getObject(3,LocalDateTime.class)), original.subjectId(), target.scopeType(),
                    target.tenantId()==null?0:target.tenantId(), target.scopeId()==null?0:target.scopeId());
            if(rows.size()!=2) throw rejected("Both target strong states required");
            var global=rows.stream().filter(row->"GLOBAL".equals(row.scope())).findFirst().orElseThrow();
            var scoped=rows.stream().filter(row->target.scopeType().equals(row.scope())).findFirst().orElseThrow();
            var current=TokenSecurityStates.effective(original.subjectId(),target.tenantId(),target.scopeType(),target.scopeId(),global.version(),scoped.version(),global.notBefore(),scoped.notBefore());
            String targetKey=target.tenantId()==null?"PLATFORM":"TENANT:"+target.tenantId();
            var acceptedFactors=new java.util.ArrayList<CredentialRealmProof>();
            for(var factor:targetFactors){
                if("FACTOR_PASSWORD".equals(factor.factorAuthority())){acceptedFactors.add(factor);continue;}
                if(factor.realm().kind()!=CredentialRealmProof.Kind.GLOBAL&&!targetKey.equals(factor.realm().key()))continue;
                var material=jdbc.queryForList("SELECT authentication_provider,authentication_type FROM user_auth_credential WHERE id=? AND user_id=? AND credential_generation=? AND BINARY realm_key=BINARY ? FOR SHARE",factor.credentialId(),original.subjectId(),factor.credentialGeneration(),factor.realm().key());
                if(material.size()!=1)throw rejected("Original extra factor material revoked");
                if("FACTOR_TOTP".equals(factor.factorAuthority())){if(factor.realm().kind()!=CredentialRealmProof.Kind.GLOBAL)throw rejected("Account TOTP required");acceptedFactors.add(factor);continue;}
                if(jdbc.queryForList("SELECT id FROM user_auth_scope_policy WHERE credential_id=? AND BINARY scope_key=BINARY ? AND is_method_enabled=TRUE FOR SHARE",Long.class,factor.credentialId(),targetKey).size()!=1)continue;
                if(factor.realm().kind()==CredentialRealmProof.Kind.GLOBAL&&!jdbc.queryForList("SELECT id FROM user_auth_credential WHERE user_id=? AND authentication_provider=? AND authentication_type=? AND BINARY realm_key=BINARY ? FOR SHARE",Long.class,original.subjectId(),material.getFirst().get("authentication_provider"),material.getFirst().get("authentication_type"),targetKey).isEmpty())continue;
                acceptedFactors.add(factor);
            }
            var trustedFactors=List.copyOf(acceptedFactors);
            var targetUntil=JdbcCredentialRealmProofFence.lockTargetAdmission(jdbc,original.subjectId(),target,trustedFactors,clock,zone,original.authenticationUntil());
            Instant cutoff=current.tokenNotBefore().toInstant(ZoneOffset.UTC);
            if (verifiedPasswordIssuedAt.isBefore(cutoff)) throw new TargetReauthenticationRequired(target);
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){checkDeadlines(sourceUntil, targetUntil, clock.instant());}
            });
            return new AcceptedScope(new VerifiedCredentialContext.Snapshot(original.subjectId(),target.tenantId(),target.scopeType(),target.scopeId(),current.tokenSecurityVersion(),cutoff,targetUntil,targetUntil,trustedFactors,VerifiedCredentialContext.Kind.REQUEST),trustedFactors);
        });
    }
    static void checkDeadlines(Instant sourceUntil, Instant targetUntil, Instant now) {
        if (!now.isBefore(sourceUntil)) throw rejected("Source credential expired before commit");
        if (!now.isBefore(targetUntil)) throw new TargetUnavailable();
    }
    static RuntimeException unavailable(VerifiedCredentialContext.Snapshot original, Target target) {
        if (original == null || (target.scopeType().equals(original.scopeType())
                && Objects.equals(target.scopeId(), original.scopeId()))) {
            return rejected("Current scope is unavailable");
        }
        return new TargetUnavailable();
    }
    private static VerifiedCredentialContext.Rejected rejected(String reason){return new VerifiedCredentialContext.Rejected(reason);}
    private record Row(String scope,long version,LocalDateTime notBefore){}
}
