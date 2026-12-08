package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.BusinessAuthorities;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.model.IdentityRoles;
import com.tiny.platform.identityaccess.application.port.*;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.token.*;

/** Token claims use one current runtime authorization snapshot and immutable original authentication provenance. */
public final class JwtTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {
    private final ScopedUserDetailsService users;
    private final CredentialAuthenticationAcceptance admission;
    private final OidcSubjectBindings subjects;
    private final Clock clock;
    public JwtTokenCustomizer(ScopedUserDetailsService users, CredentialAuthenticationAcceptance admission, OidcSubjectBindings subjects, Clock clock) {
        this.users = Objects.requireNonNull(users);
        this.admission = Objects.requireNonNull(admission);
        this.subjects = Objects.requireNonNull(subjects);
        this.clock = Objects.requireNonNull(clock);
    }
    @Override public void customize(JwtEncodingContext context){
        try{customizeNative(context);}catch(VerifiedCredentialContext.Rejected rejected){throw invalidGrant(rejected);}
    }
    private void customizeNative(JwtEncodingContext context){
        if(AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType()))return; // Workload grants use their independent registered-service path.
        Instant now=clock.instant();boolean refresh=AuthorizationGrantType.REFRESH_TOKEN.equals(context.getAuthorizationGrantType());
        var authorization=context.getAuthorization();Authentication principal=context.getPrincipal();VerifiedCredentialContext.Snapshot original;Instant boundary;
        if(refresh){
            if(authorization==null||authorization.getRefreshToken()==null||!authorization.getRefreshToken().isActive())throw rejected();
            var grant=OriginalAuthenticationGrantCodec.decode(authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),now);
            if(!grant.authorizationId().equals(authorization.getId())||grant.originalRefreshGrantUntil()==null)throw rejected();
            original=grant.originalAuthentication();boundary=admission.validateRefresh(original,grant.originalRefreshGrantUntil());
            Object stored=authorization.getAttribute(Principal.class.getName());
            if (!(stored instanceof MultiFactorAuthenticationToken originPrincipal)
                    || !original.equals(originPrincipal.getOriginalAuthentication())) throw rejected();
            principal = originPrincipal;
        }else{
            if(!(principal instanceof MultiFactorAuthenticationToken token)||token.getOriginalAuthentication()==null)throw rejected();
            original=token.getOriginalAuthentication();boundary=admission.validateOriginal(original.originalFactors(),original);
            if(authorization!=null){Object evidence=authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE);if(evidence!=null){var grant=OriginalAuthenticationGrantCodec.decode(evidence,now);if(!grant.authorizationId().equals(authorization.getId())||!grant.originalAuthentication().equals(original))throw rejected();}}
        }
        if(principal==null||!principal.isAuthenticated())throw rejected();
        var claims=context.getClaims();Instant proposed=claims.build().getExpiresAt();if(proposed==null||!now.isBefore(boundary))throw rejected();Instant expires=proposed.isBefore(boundary)?proposed:boundary;if(!now.isBefore(expires))throw rejected();claims.expiresAt(expires);
        Long oldTenant=TenantContext.getActiveTenantId(),oldScope=TenantContext.getActiveScopeId();String oldType=TenantContext.getActiveScopeType(),oldSource=TenantContext.getTenantSource();
        var execution=refresh?new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),boundary,original.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION):original;
        try(var ignored=VerifiedCredentialContext.bind(execution)){
            TenantContext.setActiveTenantId(original.tenantId());TenantContext.setActiveScopeType(original.scopeType());TenantContext.setActiveScopeId(original.scopeId());TenantContext.setTenantSource("original-oauth-grant");
            SecurityUser scoped;
            try {
                scoped = users.loadUserById(original.subjectId());
            } catch (UsernameNotFoundException unavailable) {
                throw rejected();
            }
            if(scoped==null||scoped.getUserId()==null||scoped.getUserId()!=original.subjectId()||!Objects.equals(scoped.getActiveTenantId(),original.tenantId())||scoped.getPermissionsVersion()==null||scoped.getPermissionsVersion().isBlank())throw rejected();
            var tokenType = context.getTokenType();
            boolean idToken = tokenType != null && OidcParameterNames.ID_TOKEN.equals(tokenType.getValue());
            if (!idToken && !OAuth2TokenType.ACCESS_TOKEN.equals(tokenType)) throw rejected();
            var server = context.getAuthorizationServerContext();
            if (server == null || server.getIssuer() == null || server.getIssuer().isBlank()) throw rejected();
            String issuer = server.getIssuer();
            String priorSubject = refresh ? previousSubject(authorization, issuer) : null;
            String subject = subjects.resolve(issuer, original.subjectId());
            if (subject == null || subject.isBlank() || priorSubject != null && !priorSubject.equals(subject)) throw rejected();
            claims.subject(subject);
            var authTime = original.originalFactors().stream().map(CredentialRealmProof::verifiedAt)
                    .min(Instant::compareTo).orElseThrow().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            claims.claim("auth_time", idToken ? Date.from(authTime) : authTime.getEpochSecond());
            var amr = AuthenticationFactorAuthorities.toAmr(original.originalFactors());
            if (!amr.isEmpty()) claims.claim("amr", amr);

            if (idToken) {
                // JwtGenerator supplies the audience, nonce and session claims.
                return;
            }

            claims.audience(new ArrayList<>(List.of(resourceAudience(context))));
            context.getJwsHeader().type(NativeAccessTokenAudience.JWT_TYPE);
            var authorities = scoped.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .filter(BusinessAuthorities::isBusinessAction)
                .distinct().sorted().collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            var signedFactors=original.originalFactors().stream().map(proof->{var value=new LinkedHashMap<String,Object>();value.put("authority",proof.factorAuthority());value.put("verifiedAt",proof.verifiedAt().toString());value.put("credentialId",Long.toString(proof.credentialId()));value.put("credentialGeneration",Long.toString(proof.credentialGeneration()));value.put("realmKey",proof.realm().key());value.put("verificationOrigin",new LinkedHashMap<>(VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin())));return value;}).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            claims.claim("userId", original.subjectId());
            claims.claim("username", scoped.getUsername());
            claims.claim("activeScopeType", original.scopeType());
            if ("TENANT".equals(original.scopeType())) {
                claims.claim("activeScopeId", original.scopeId());
                claims.claim("activeTenantId", original.tenantId());
            }
            claims.claim("permissionsVersion", scoped.getPermissionsVersion());
            claims.claim("authorities", authorities);
            claims.claim("roles", new ArrayList<>(IdentityRoles.fromRoleCodes(scoped.getRoleCodes())));
            claims.claim("tokenSecurityVersion",original.tokenSecurityVersion());claims.claim("tokenNotBefore",original.tokenNotBefore().toString());claims.claim(JwtVerifiedFactors.CLAIM,signedFactors);claims.claim("client_id",context.getRegisteredClient().getClientId());
        }finally{TenantContext.setActiveTenantId(oldTenant);TenantContext.setActiveScopeType(oldType);TenantContext.setActiveScopeId(oldScope);TenantContext.setTenantSource(oldSource);}
    }

    private static String resourceAudience(JwtEncodingContext context) {
        var authorization = context.getAuthorization();
        OAuth2AuthorizationRequest request = authorization == null ? null
            : authorization.getAttribute(OAuth2AuthorizationRequest.class.getName());
        Object resource = request == null ? null
            : request.getAdditionalParameters().get(NativeAccessTokenAudience.RESOURCE_PARAMETER);
        String audience = resource == null ? NativeAccessTokenAudience.PLATFORM
            : resource instanceof String value ? value : "";
        if (!NativeAccessTokenAudience.isSupported(audience)) {
            throw new OAuth2AuthenticationException("invalid_target");
        }
        if (context.getAuthorizationGrant() instanceof OAuth2AuthorizationGrantAuthenticationToken grant
                && grant.getAdditionalParameters().containsKey(NativeAccessTokenAudience.RESOURCE_PARAMETER)
                && !audience.equals(grant.getAdditionalParameters().get(NativeAccessTokenAudience.RESOURCE_PARAMETER))) {
            throw new OAuth2AuthenticationException("invalid_target");
        }
        return audience;
    }
    private static String previousSubject(org.springframework.security.oauth2.server.authorization.OAuth2Authorization authorization, String issuer) {
        var access = authorization.getAccessToken();
        String accessSubject = access == null ? null : issuedSubject(access.getClaims(), issuer);
        var id = authorization.getToken(OidcIdToken.class);
        if (id == null) return accessSubject;
        String idSubject = issuedSubject(id.getToken().getClaims(), issuer);
        if (accessSubject != null && !idSubject.equals(accessSubject)) throw rejected();
        return idSubject;
    }

    private static String issuedSubject(Map<String, Object> claims, String issuer) {
        if (claims == null || !issuer.equals(Objects.toString(claims.get("iss"), null))
                || !(claims.get("sub") instanceof String subject) || subject.isBlank()) throw rejected();
        return subject;
    }

    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original OAuth actor, scope or credential grant is invalid");}
    private static org.springframework.security.oauth2.core.OAuth2AuthenticationException invalidGrant(VerifiedCredentialContext.Rejected rejected){return new org.springframework.security.oauth2.core.OAuth2AuthenticationException(new org.springframework.security.oauth2.core.OAuth2Error(org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_GRANT,"Original native authentication grant rejected",null),rejected);}
}
