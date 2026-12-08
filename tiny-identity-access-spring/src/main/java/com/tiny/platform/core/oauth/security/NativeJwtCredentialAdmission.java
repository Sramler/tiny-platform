package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.time.*;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Signed JWT admission never initializes strong state or interprets routing headers as authentication. */
public final class NativeJwtCredentialAdmission {
    public interface Boundary extends AutoCloseable { @Override void close(); }
    private final JdbcTemplate jdbc;private final Clock clock;private final String issuer;private final CredentialAuthenticationAcceptance admission;
    public NativeJwtCredentialAdmission(DataSource source,Clock clock,String issuer,CredentialAuthenticationAcceptance admission){this.admission=Objects.requireNonNull(admission);this.issuer=Objects.requireNonNull(issuer);if(issuer.isBlank())throw new IllegalArgumentException("Explicit gRPC token issuer required");jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);this.clock=Objects.requireNonNull(clock);}
    public Boundary bind(Jwt jwt){
        clearContexts();
        try{
            if(!"RS256".equals(jwt.getHeaders().get("alg"))||jwt.getIssuer()==null||!issuer.equals(jwt.getIssuer().toString())
                    || !NativeAccessTokenAudience.isFor(jwt, NativeAccessTokenAudience.NUMBERING))throw rejected();
            Instant now=clock.instant();if(jwt.getIssuedAt()==null||jwt.getExpiresAt()==null||!now.isBefore(jwt.getExpiresAt())||jwt.getIssuedAt().isAfter(now))throw rejected();
            long actor=id(jwt.getClaim("userId"));Object scopeClaim=jwt.getClaim("activeScopeType");if(!(scopeClaim instanceof String scope)||!(scope.equals("TENANT")||scope.equals("PLATFORM")))throw rejected();
            Long tenant=null,scopeId=null;
            if(scope.equals("TENANT")){tenant=id(jwt.getClaim("activeTenantId"));scopeId=id(jwt.getClaim("activeScopeId"));if(!tenant.equals(scopeId))throw rejected();}
            else if(jwt.getClaim("activeTenantId")!=null||jwt.getClaim("activeScopeId")!=null)throw rejected();
            Object versionClaim=jwt.getClaim("tokenSecurityVersion");if(!(versionClaim instanceof String version)||!version.matches("[0-9a-f]{64}"))throw rejected();
            Object cutoffClaim=jwt.getClaim("tokenNotBefore");if(!(cutoffClaim instanceof String cutoffText))throw rejected();
            Instant signedCutoff=Instant.parse(cutoffText);if(!signedCutoff.toString().equals(cutoffText))throw rejected();
            var rows=jdbc.query("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type",
                    (rs,n)->new Row(rs.getString(1),rs.getLong(2),rs.getObject(3,LocalDateTime.class)),actor,scope,tenant==null?0:tenant,scopeId==null?0:scopeId);
            if(rows.size()!=2)throw rejected();var global=rows.stream().filter(row->row.scope().equals("GLOBAL")).findFirst().orElseThrow();var scoped=rows.stream().filter(row->row.scope().equals(scope)).findFirst().orElseThrow();
            var current=TokenSecurityStates.effective(actor,tenant,scope,scopeId,global.version(),scoped.version(),global.cutoff(),scoped.cutoff());Instant cutoff=current.tokenNotBefore().toInstant(ZoneOffset.UTC);
            if(!version.equals(current.tokenSecurityVersion())||!signedCutoff.equals(cutoff)||jwt.getIssuedAt().getEpochSecond()<signedCutoff.getEpochSecond())throw rejected();
            var decoded=VerifiedJwtFactorClaims.decode(jwt.getClaim("verified_factors"),now,jwt.getIssuedAt());
            var authorities=VerifiedJwtFactorClaims.authorities(decoded,actor);
            var proofs=authorities.stream().filter(RealmVerifiedFactorAuthority.class::isInstance).map(RealmVerifiedFactorAuthority.class::cast).map(RealmVerifiedFactorAuthority::proof).toList();
            if(proofs.stream().noneMatch(proof->(proof.factorAuthority().equals("FACTOR_PASSWORD")||proof.factorAuthority().equals("FACTOR_OAUTH2"))&&!proof.verifiedAt().isBefore(signedCutoff)))throw rejected();
            Instant until=com.tiny.platform.identityaccess.application.model.AuthenticationLifetime.jwt(now,jwt.getIssuedAt(),jwt.getExpiresAt());
            var original=new VerifiedCredentialContext.Snapshot(actor,tenant,scope,scopeId,version,signedCutoff,until,until,proofs,VerifiedCredentialContext.Kind.REQUEST);
            Instant materialUntil=admission.validateOriginal(proofs,original);
            if(!now.isBefore(materialUntil))throw rejected();
            Instant effectiveUntil=materialUntil.isBefore(until)?materialUntil:until;
            original=new VerifiedCredentialContext.Snapshot(actor,tenant,scope,scopeId,version,signedCutoff,until,effectiveUntil,proofs,VerifiedCredentialContext.Kind.REQUEST);
            var authentication=new JwtAuthenticationToken(jwt,authorities,Long.toString(actor));var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(authentication);SecurityContextHolder.setContext(context);
            TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeType(scope);TenantContext.setActiveScopeId(scopeId);
            VerifiedCredentialContext.bind(original);
            return NativeJwtCredentialAdmission::clearContexts;
        }catch(RuntimeException rejected){clearContexts();throw rejected;}
    }
    private static long id(Object value){String text=value instanceof Number number?number.toString():value instanceof String string?string:null;if(text==null||!text.matches("[1-9][0-9]{0,18}"))throw rejected();return Long.parseLong(text);}
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Numbering authenticated native credential required");}
    public void clear(){clearContexts();}
    private static void clearContexts(){VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();}
    private record Row(String scope,long version,LocalDateTime cutoff){}
}
