package com.tiny.platform.application.token;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.TinyPlatformJwtGrantedAuthoritiesConverter;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.application.model.BusinessAuthorities;
import com.tiny.platform.identityaccess.application.model.IdentityRoles;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Signed token diagnostics describe issued claims, never the caller's current authorization. */
public final class PbacTokenInspectionService {
    private static final int MAX_DIAGNOSTIC_ROLE_ENTRIES = 2000;

    public record Response(List<String> authorities,List<String> authenticationMethods,List<String> roles,String permissionsVersion,
                           String activeScopeType,Long activeTenantId,Map<String,Object> claims) {}
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence grants;
    private final TransactionTemplate transaction;
    private final JwtDecoder decoder;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    public PbacTokenInspectionService(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,JwtDecoder decoder,Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.decoder=Objects.requireNonNull(decoder);
        this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        grants=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public Response inspect(String token) {
        if(token==null||token.isBlank()||token.length()>16384)throw new IllegalArgumentException("Invalid diagnostic token");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Token inspection must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0
            ||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null
            ||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Current platform subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return grants.execute(actor,((registry).requireExecutionPoints(Set.of("platform-token.inspect")).action()),authority->{
                Jwt jwt;
                try {jwt=decoder.decode(token);}catch(JwtException invalid){throw new IllegalArgumentException("Token validation failed");}
                Instant now=clock.instant();
                if(jwt==null||jwt.getExpiresAt()==null||!now.isBefore(jwt.getExpiresAt()))throw new IllegalArgumentException("Expired or incomplete diagnostic token");
                Long target=positiveId(jwt.getClaim("userId"));String targetScope=text(jwt.getClaim("activeScopeType"));
                Long tenant=jwt.getClaim("activeTenantId")==null?null:positiveId(jwt.getClaim("activeTenantId"));
                if(!Set.of("PLATFORM","TENANT").contains(targetScope==null?"":targetScope)||("TENANT".equals(targetScope)?tenant==null:tenant!=null))throw new IllegalArgumentException("Invalid diagnostic scope");
                var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                Instant deadline=authority.validUntil();if(jwt.getExpiresAt().isBefore(deadline))deadline=jwt.getExpiresAt();
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tokenSubjectId")),new PolicyModel.Text(target.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tokenScopeType")),new PolicyModel.Text(targetScope));
                if(tenant!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tokenTenantId")),new PolicyModel.Text(tenant.toString()));
                if(jwt.getIssuer()!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"issuer")),new PolicyModel.Text(jwt.getIssuer().toString()));
                var sourceGrants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("token-diagnostic"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                String fingerprint=fingerprint(token);
                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-token.inspect")).action()),("token-diagnostic"),true,facts,now);
                final Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,sourceGrants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),deadline);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(until);}});
                var snapshot=new PbacExecutionService.Snapshot(fingerprint,request,sourceGrants,bundle,release.epoch(),now,until);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("platform-token.inspect"),fingerprint),()->{
                    var result = projectValidatedToken(jwt, clock);
                    fresh(until);return result;
                });
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current token inspection authority required",denied);}
    }
    static Response projectValidatedToken(Jwt jwt, Clock clock) {
        Object roleClaim = jwt.getClaims().getOrDefault("roles", jwt.getClaim("roleCodes"));
        if (roleClaim instanceof Collection<?> entries && entries.size() > MAX_DIAGNOSTIC_ROLE_ENTRIES) {
            throw new IllegalArgumentException("Role collection exceeds diagnostic limit");
        }
        var projection = new LinkedHashMap<String,Object>();
        for (String name : List.of("iss", "sub", "aud", "iat", "nbf", "exp", "jti", "userId",
                "activeScopeType", "activeTenantId", "permissionsVersion")) {
            if (jwt.hasClaim(name)) projection.put(name, jwt.getClaim(name));
        }
        var methods = new TinyPlatformJwtGrantedAuthoritiesConverter(clock).convert(jwt).stream()
            .filter(RealmVerifiedFactorAuthority.class::isInstance)
            .map(RealmVerifiedFactorAuthority.class::cast)
            .map(authority -> authority.proof().authenticationMethod())
            .distinct().sorted().toList();
        Object tenantId = jwt.getClaim("activeTenantId");
        var roles = IdentityRoles.fromSignedClaims(jwt.getClaims());
        return new Response(BusinessAuthorities.fromSignedClaims(jwt.getClaims()), methods,
            roles, text(jwt.getClaim("permissionsVersion")),
            text(jwt.getClaim("activeScopeType")), tenantId == null ? null : positiveId(tenantId),
            Collections.unmodifiableMap(projection));
    }

    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Token inspection authorization expired");}
    private static Long positiveId(Object value){if(!(value instanceof Number n))throw new IllegalArgumentException("Stable numeric token subject/tenant required");try{long id=new java.math.BigDecimal(n.toString()).longValueExact();if(id<=0)throw new ArithmeticException();return id;}catch(ArithmeticException|NumberFormatException invalid){throw new IllegalArgumentException("Invalid diagnostic identity");}}
    private static String text(Object value){if(value==null)return null;if(!(value instanceof String s)||s.isBlank()||s.length()>1024)throw new IllegalArgumentException("Invalid diagnostic text");return s;}
    private static String fingerprint(String token){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
