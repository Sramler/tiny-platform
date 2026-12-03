package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.port.*;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.server.authorization.*;

/** Native user grants retain one immutable actor/scope/credential origin and first refresh boundary across rotation. */
public final class OriginalCredentialOAuth2AuthorizationService implements OAuth2AuthorizationService {
    private final OAuth2AuthorizationService delegate;private final CredentialAuthenticationAcceptance admission;private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;private final org.springframework.transaction.support.TransactionTemplate tx;
    public OriginalCredentialOAuth2AuthorizationService(javax.sql.DataSource source,OAuth2AuthorizationService delegate,CredentialAuthenticationAcceptance admission,Clock clock){this.delegate=Objects.requireNonNull(delegate);this.admission=Objects.requireNonNull(admission);this.clock=Objects.requireNonNull(clock);jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);jdbc.setQueryTimeout(5);tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);}
    @Override public void save(OAuth2Authorization authorization){
        try{saveNative(authorization);}catch(VerifiedCredentialContext.Rejected rejected){throw invalidGrant(rejected);}
    }
    private void saveNative(OAuth2Authorization authorization){
        if(AuthorizationGrantType.CLIENT_CREDENTIALS.equals(authorization.getAuthorizationGrantType())){delegate.save(authorization);return;}
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("OAuth grant persistence must own its transaction");
        // Validate actual original authentication before the owned store transaction; strong reset cannot turn these counters into new credentials.
        Object suppliedEvidence=authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE);
        OriginalAuthenticationGrant supplied=suppliedEvidence==null?null:OriginalAuthenticationGrantCodec.decode(suppliedEvidence,clock.instant());
        if(supplied!=null&&supplied.originalRefreshGrantUntil()!=null)admission.validateRefresh(supplied.originalAuthentication(),supplied.originalRefreshGrantUntil());
        else if(supplied!=null)admission.validateOriginal(supplied.originalAuthentication().originalFactors(),supplied.originalAuthentication());
        else {Object login=authorization.getAttribute(Principal.class.getName());if(!(login instanceof MultiFactorAuthenticationToken token)||token.getOriginalAuthentication()==null)throw rejected();
            var canonical=token.getOriginalAuthentication();var request=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
            if(request==null||request.kind()!=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST||request.subjectId()!=canonical.subjectId()||!java.util.Objects.equals(request.tenantId(),canonical.tenantId())||!request.scopeType().equals(canonical.scopeType())||!java.util.Objects.equals(request.scopeId(),canonical.scopeId())||!request.tokenSecurityVersion().equals(canonical.tokenSecurityVersion())||!request.tokenNotBefore().equals(canonical.tokenNotBefore())||!request.originalFactors().equals(canonical.originalFactors())||!request.authenticationUntil().equals(canonical.authenticationUntil())||request.authorityUntil().isAfter(canonical.authorityUntil()))throw rejected();
            admission.validateOriginal(request.originalFactors(),request);
        }
        final VerifiedCredentialContext.Snapshot held;
        if(supplied!=null&&supplied.originalRefreshGrantUntil()!=null){
            var origin=supplied.originalAuthentication();
            held=new VerifiedCredentialContext.Snapshot(origin.subjectId(),origin.tenantId(),origin.scopeType(),origin.scopeId(),origin.tokenSecurityVersion(),origin.tokenNotBefore(),origin.authenticationUntil(),supplied.originalRefreshGrantUntil(),origin.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION);
        }else held=supplied!=null?supplied.originalAuthentication():Objects.requireNonNull(VerifiedCredentialContext.current());
        tx.executeWithoutResult(status->{
        admission.lockOriginalWithinTransaction(held);
        jdbc.queryForList("SELECT id FROM oauth2_authorization WHERE id=? FOR UPDATE",String.class,authorization.getId());
        var previous=delegate.findById(authorization.getId());OriginalAuthenticationGrant original;
        if(previous!=null){original=read(previous);Object suppliedPrior=authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE);if(suppliedPrior!=null&&!OriginalAuthenticationGrantCodec.decode(suppliedPrior,clock.instant()).equals(original))throw rejected();}
        else{
            if(authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE)!=null)throw rejected();
            Object principal=authorization.getAttribute(Principal.class.getName());if(!(principal instanceof MultiFactorAuthenticationToken token)||token.getOriginalAuthentication()==null)throw rejected();
            var snapshot=token.getOriginalAuthentication();
            original=new OriginalAuthenticationGrant(authorization.getId(),snapshot,null,null);
        }
        if(!original.authorizationId().equals(authorization.getId()))throw rejected();
        Object retainedPrincipal=authorization.getAttribute(Principal.class.getName());
        if(!(retainedPrincipal instanceof MultiFactorAuthenticationToken retained)||retained.getOriginalAuthentication()==null||!retained.getOriginalAuthentication().equals(original.originalAuthentication()))throw rejected();
        var refresh=authorization.getRefreshToken();if(refresh!=null&&original.originalRefreshGrantUntil()==null){
            var token=refresh.getToken();Instant issued=token.getIssuedAt(),expires=token.getExpiresAt();if(issued==null||expires==null||issued.isAfter(clock.instant())||!expires.isAfter(issued))throw rejected();
            // First issuance is authorized by the actual unexpired interactive origin. Only this transition can establish a refresh boundary.
            var snapshot=original.originalAuthentication();
            original=new OriginalAuthenticationGrant(original.authorizationId(),snapshot,issued,expires);
        }
        // Rotated refresh token expiry is narrowed to the first grant horizon by the issuer. Reject an issuer that attempts renewal here.
        if(refresh!=null&&refresh.getToken().getExpiresAt()!=null&&refresh.getToken().getExpiresAt().isAfter(original.originalRefreshGrantUntil()))throw rejected();
        if(authorization.getAccessToken()!=null&&original.originalRefreshGrantUntil()!=null&&authorization.getAccessToken().getToken().getExpiresAt().isAfter(original.originalRefreshGrantUntil()))throw rejected();
        delegate.save(OAuth2Authorization.from(authorization).attribute(OriginalAuthenticationGrantCodec.ATTRIBUTE,OriginalAuthenticationGrantCodec.encode(original)).build());
        });
    }
    public OriginalAuthenticationGrant read(OAuth2Authorization authorization){var original=OriginalAuthenticationGrantCodec.decode(authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant());if(!original.authorizationId().equals(authorization.getId()))throw rejected();return original;}
    @Override public void remove(OAuth2Authorization authorization){
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("OAuth grant removal must own its transaction");
        tx.executeWithoutResult(status->{jdbc.queryForList("SELECT id FROM oauth2_authorization WHERE id=? FOR UPDATE",String.class,authorization.getId());delegate.remove(authorization);});
    }
    @Override public OAuth2Authorization findById(String id){return delegate.findById(id);}
    @Override public OAuth2Authorization findByToken(String token, OAuth2TokenType type) {
        var authorization = delegate.findByToken(token, type);
        if (authorization == null || !OAuth2TokenType.REFRESH_TOKEN.equals(type)) return authorization;
        var stored = authorization.getToken(OidcIdToken.class);
        if (stored == null) return authorization;

        var idToken = stored.getToken();
        Object value = idToken.getClaims().get(IdTokenClaimNames.AUTH_TIME);
        if (value == null) return authorization;
        // Spring reads auth_time as Date before its ID-token customizer runs.
        // Older rows hold NumericDate seconds; our JDBC JSON mapper can return them as text.
        if (!(value instanceof Date || value instanceof Integer || value instanceof Long
                || value instanceof String || value instanceof Instant)) {
            throw invalidGrant(rejected());
        }
        Date authTime;
        try {
            var time = idToken.getAuthenticatedAt();
            if (time == null || time.isBefore(Instant.EPOCH) || idToken.getIssuedAt() == null || time.isAfter(idToken.getIssuedAt())) {
                throw invalidGrant(rejected());
            }
            if (value instanceof Date) return authorization;
            authTime = Date.from(time);
        } catch (DateTimeException | IllegalArgumentException | org.springframework.core.convert.ConversionException invalidTime) {
            throw invalidGrant(rejected());
        }
        var claims = new LinkedHashMap<>(idToken.getClaims());
        claims.put(IdTokenClaimNames.AUTH_TIME, authTime);
        var forRefresh = new OidcIdToken(idToken.getTokenValue(), idToken.getIssuedAt(), idToken.getExpiresAt(), claims);
        // Replacing only the token object retains the original metadata (including invalidation).
        return OAuth2Authorization.from(authorization).token(forRefresh).build();
    }
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original native OAuth grant identity, scope or lifetime mismatch");}
    private static org.springframework.security.oauth2.core.OAuth2AuthenticationException invalidGrant(VerifiedCredentialContext.Rejected rejected){return new org.springframework.security.oauth2.core.OAuth2AuthenticationException(new org.springframework.security.oauth2.core.OAuth2Error(org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_GRANT,"Original native authentication grant rejected",null),rejected);}
}
