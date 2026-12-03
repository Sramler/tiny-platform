package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationVerificationStore;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialRealmProofFence;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Independent session proof; never mutates login MFA, grants, accounts or original authentication timestamps. */
public final class NativeOperationVerification implements OperationVerification.Gate {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(NativeOperationVerification.class);
    public static final String SESSION_KEY="tiny.operation-verification.v1";
    public record Receipt(String action,String revision,VerifiedCredentialContext.Snapshot original,CredentialRealmProof proof) implements java.io.Serializable {}
    public record Challenge(String nonce,String action,String revision,Set<OperationVerification.Method> availableMethods,int maxAgeSeconds,Instant expiresAt,String unavailableReason) implements java.io.Serializable {
        public Challenge {availableMethods=Set.copyOf(availableMethods);}
    }
    public record Pending(Challenge challenge,VerifiedCredentialContext.Snapshot original) implements java.io.Serializable {}
    private final JdbcTemplate jdbc;
    private final JdbcOperationVerificationStore store;
    private final TransactionTemplate tx;
    private final java.util.function.Supplier<CredentialRealmVerifier> password;
    private final java.util.function.Supplier<CredentialTotpVerifier> totp;
    private final OriginalCredentialTransactionFence originalFence;
    private final Clock clock;
    private final ZoneId zone;
    public NativeOperationVerification(DataSource source,PlatformTransactionManager manager,CredentialRealmVerifier password,CredentialTotpVerifier totp,OriginalCredentialTransactionFence originalFence,Clock clock,ZoneId zone){
        this(source,manager,()->password,()->totp,originalFence,clock,zone);
    }
    public NativeOperationVerification(DataSource source,PlatformTransactionManager manager,java.util.function.Supplier<CredentialRealmVerifier> password,java.util.function.Supplier<CredentialTotpVerifier> totp,OriginalCredentialTransactionFence originalFence,Clock clock,ZoneId zone){
        jdbc=new JdbcTemplate(source);store=new JdbcOperationVerificationStore(jdbc);tx=new TransactionTemplate(manager);this.password=password;this.totp=totp;this.originalFence=originalFence;this.clock=clock;this.zone=zone;
    }
    public static String key(String action){var o=original();return o.scopeType()+":"+o.scopeId()+":"+action;}
    public Challenge challenge(String action,java.util.function.BiConsumer<String,Object> save){
        var o=original();
        return tx.execute(status->{
            originalFence.lockOriginal(o);var requirement=store.read(scope(o),action);
            if(!requirement.required())throw new IllegalArgumentException("This operation has no additional verification requirement");
            var available=EnumSet.noneOf(OperationVerification.Method.class);
            // Only native password sessions currently have supported independent verification adapters.
            var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            boolean nativePassword=authentication instanceof com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken token&&"LOCAL".equals(token.getAuthenticationProvider())&&o.originalFactors().stream().anyMatch(p->p.factorAuthority().equals("FACTOR_PASSWORD"));
            if(nativePassword){
                var types=jdbc.queryForList("SELECT authentication_type FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND realm_key='GLOBAL' AND (expires_at IS NULL OR expires_at>?) AND (authentication_type='PASSWORD' OR (authentication_type='TOTP' AND JSON_TYPE(JSON_EXTRACT(authentication_configuration,'$.activated'))='BOOLEAN' AND JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.activated'))='true'))",String.class,o.subjectId(),LocalDateTime.ofInstant(clock.instant(),zone));
                for(var method:requirement.methods())if(types.contains(method.name())&&(method==OperationVerification.Method.PASSWORD?password.get()!=null:totp.get()!=null))available.add(method);
            }
            jdbc.queryForList("SELECT id FROM `user` WHERE id=? FOR UPDATE",Long.class,o.subjectId());
            jdbc.update("DELETE FROM operation_verification_challenge WHERE subject_id=? AND expires_at<=?",o.subjectId(),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
            Integer pending=jdbc.queryForObject("SELECT COUNT(*) FROM operation_verification_challenge WHERE subject_id=? AND consumed=FALSE",Integer.class,o.subjectId());
            if(pending==null||pending>=16)throw new AccessDeniedException("Verification challenge budget exceeded; wait for pending challenges to expire");
            var challenge=new Challenge(UUID.randomUUID().toString(),action,requirement.revision(),available,requirement.maxAgeSeconds(),min(clock.instant().plusSeconds(120),min(o.authenticationUntil(),o.authorityUntil())),available.isEmpty()?"当前认证类型和已绑定因子没有满足此操作要求的验证方式，请联系治理负责人":"");
            jdbc.update("INSERT INTO operation_verification_challenge(nonce,subject_id,expires_at,consumed) VALUES(?,?,?,FALSE)",challenge.nonce(),o.subjectId(),LocalDateTime.ofInstant(challenge.expiresAt(),ZoneOffset.UTC));
            save.accept("challenge:"+challenge.nonce(),new Pending(challenge,o));return challenge;
        });
    }
    public void cancel(String nonce){if(nonce==null||!nonce.matches("[0-9a-f-]{36}"))throw new IllegalArgumentException("Canonical challenge nonce required");var o=original();tx.executeWithoutResult(status->{originalFence.lockOriginal(o);jdbc.update("DELETE FROM operation_verification_challenge WHERE nonce=? AND subject_id=?",nonce,o.subjectId());});}
    public Receipt verify(Pending pending,String nonce,OperationVerification.Method method,String secret){
        if(method==null)throw new IllegalArgumentException("Verification method required");
        var o=original();var challenge=pending.challenge();
        if(!sameAuthentication(pending.original(),o)||!challenge.nonce().equals(nonce)||!clock.instant().isBefore(challenge.expiresAt())||!challenge.availableMethods().contains(method))throw new AccessDeniedException("Current session challenge and supported factor required");
        if(secret==null||secret.isBlank()||secret.length()>1024)throw new IllegalArgumentException("Verification value required");
        tx.executeWithoutResult(status->{
            originalFence.lockOriginal(o);
            var current=store.read(scope(o),challenge.action());
            if(!current.required()||!current.revision().equals(challenge.revision())||!current.methods().contains(method)||jdbc.update("UPDATE operation_verification_challenge SET consumed=TRUE WHERE nonce=? AND subject_id=? AND consumed=FALSE AND expires_at>?",nonce,o.subjectId(),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC))!=1)throw new AccessDeniedException("Current single-use verification challenge required");
        });
        var target=target(o);
        if(method==OperationVerification.Method.PASSWORD?password.get()==null:totp.get()==null)throw new AccessDeniedException("No verifier is installed for this authentication method");
        var proof=method==OperationVerification.Method.PASSWORD?password.get().verifyPassword(o.subjectId(),target,secret):totp.get().verify(o.originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_PASSWORD")).findFirst().orElseThrow(),target,secret,o.authenticationUntil());
        var receipt=new Receipt(challenge.action(),challenge.revision(),o,proof);
        tx.executeWithoutResult(status->{if(!clock.instant().isBefore(challenge.expiresAt()))throw new AccessDeniedException("Verification challenge expired");originalFence.lockOriginal(o);var requirement=store.read(scope(o),challenge.action());validate(requirement,receipt,o,o.authenticationUntil());});
        LOG.info("OPERATION_VERIFICATION_VERIFIED subject={} scope={} action={} revision={} method={}",o.subjectId(),o.scopeType(),receipt.action(),receipt.revision(),method);
        return receipt;
    }
    public Instant check(PolicyModel.Request request,Instant until){
        try{return checkCurrent(request,until);}catch(OperationVerification.Required failure){LOG.info("OPERATION_VERIFICATION_REQUIRED subject={} scope={} action={} revision={}",request.subjectId(),request.subjectScope(),request.action(),failure.requirement().revision());throw failure;}
    }
    /** Only server-persisted delegation evidence may carry an interactive receipt into a worker. */
    public Instant checkDelegated(PolicyModel.Request request,Instant until,Receipt receipt){
        var requirement=store.read(request.subjectScope(),request.action());
        if(!requirement.required())return until;
        var current=VerifiedCredentialContext.current();
        if(current==null||current.kind()!=VerifiedCredentialContext.Kind.DELEGATION||receipt==null
            ||!request.subjectId().equals(Long.toString(current.subjectId()))||!request.subjectScope().equals(scope(current)))
            throw new AccessDeniedException("Persisted operation verification required by current resource configuration");
        var captured=receipt.original();
        var interaction=new VerifiedCredentialContext.Snapshot(current.subjectId(),current.tenantId(),current.scopeType(),current.scopeId(),current.tokenSecurityVersion(),current.tokenNotBefore(),current.authenticationUntil(),current.authorityUntil(),current.originalFactors(),VerifiedCredentialContext.Kind.REQUEST);
        if(captured.kind()!=VerifiedCredentialContext.Kind.REQUEST||!sameAuthentication(captured,interaction))
            throw new AccessDeniedException("Delegated verification original identity changed");
        try {
            // Retain the delegated deadline; never bind a newer interaction or manufacture factor time.
            Instant deadline=min(until,current.authorityUntil());
            try(var bound=VerifiedCredentialContext.bind(interaction)) { deadline=validate(requirement,receipt,interaction,deadline); }
            originalFence.guardUntil(clock.instant(),deadline);return deadline;
        } catch(OperationVerification.Required invalid) {
            throw new AccessDeniedException("Persisted operation verification expired or configuration changed",invalid);
        }
    }
    private Instant checkCurrent(PolicyModel.Request request,Instant until){
        var requirement=store.read(request.subjectScope(),request.action());
        if(!requirement.required())return until;
        var o=VerifiedCredentialContext.current();
        if(o==null||o.kind()!=VerifiedCredentialContext.Kind.REQUEST||!request.subjectId().equals(Long.toString(o.subjectId()))||!request.subjectScope().equals(scope(o)))throw new OperationVerification.Required(requirement);
        var evidence=OperationVerification.evidence(key(request.action()));
        if(!(evidence instanceof Receipt receipt))throw new OperationVerification.Required(requirement);
        Instant deadline=validate(requirement,receipt,o,until);
        originalFence.guardUntil(clock.instant(),deadline);return deadline;
    }
    private Instant validate(OperationVerification.Requirement requirement,Receipt receipt,VerifiedCredentialContext.Snapshot o,Instant until){
        var proof=receipt.proof();var now=clock.instant();
        var method=switch(proof.factorAuthority()){case "FACTOR_PASSWORD"->OperationVerification.Method.PASSWORD;case "FACTOR_TOTP"->OperationVerification.Method.TOTP;default->null;};
        Instant deadline=min(receipt.original().authorityUntil(),min(until,min(o.authenticationUntil(),min(o.authorityUntil(),proof.verifiedAt().plusSeconds(requirement.maxAgeSeconds())))));
        if(!requirement.required()||!sameAuthentication(receipt.original(),o)||!receipt.action().equals(requirement.action())||!receipt.revision().equals(requirement.revision())||method==null||!requirement.methods().contains(method)||proof.verifiedAt().isAfter(now)||!now.isBefore(deadline))throw new OperationVerification.Required(requirement);
        originalFence.lockOriginal(o);
        return JdbcCredentialRealmProofFence.lock(jdbc,o.subjectId(),target(o),List.of(proof),clock,zone,deadline);
    }
    private static VerifiedCredentialContext.Snapshot original(){var o=VerifiedCredentialContext.current();if(o==null||o.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw new AccessDeniedException("Current original interactive authentication required");return o;}
    private static PolicyModel.Scope scope(VerifiedCredentialContext.Snapshot o){return new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(o.scopeType()),o.scopeId()==null?"platform":o.scopeId().toString());}
    private static ActiveScopeCredentialAcceptance.Target target(VerifiedCredentialContext.Snapshot o){return new ActiveScopeCredentialAcceptance.Target(o.scopeType(),o.tenantId(),o.scopeId());}
    // Session idle deadlines vary per request; they are execution bounds, not authentication identity.
    // Keep every immutable credential field exact and cap receipts by both captured and current bounds.
    public static boolean sameAuthentication(VerifiedCredentialContext.Snapshot captured,VerifiedCredentialContext.Snapshot current){
        return new VerifiedCredentialContext.Snapshot(captured.subjectId(),captured.tenantId(),captured.scopeType(),captured.scopeId(),captured.tokenSecurityVersion(),captured.tokenNotBefore(),captured.authenticationUntil(),current.authorityUntil(),captured.originalFactors(),captured.kind()).equals(current);
    }
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
}
