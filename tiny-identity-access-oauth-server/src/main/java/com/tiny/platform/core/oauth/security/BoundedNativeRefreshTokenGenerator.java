package com.tiny.platform.core.oauth.security;

import java.time.Clock;
import java.util.Objects;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.token.*;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;

/** Rotation generates new opaque material but never extends the server's first refresh grant horizon. */
public final class BoundedNativeRefreshTokenGenerator implements OAuth2TokenGenerator<OAuth2RefreshToken> {
    private final OAuth2RefreshTokenGenerator delegate=new OAuth2RefreshTokenGenerator();private final Clock clock;
    public BoundedNativeRefreshTokenGenerator(Clock clock){this.clock=Objects.requireNonNull(clock);delegate.setClock(clock);}
    @Override public OAuth2RefreshToken generate(OAuth2TokenContext context){
        try{return generateNative(context);}catch(VerifiedCredentialContext.Rejected rejected){throw invalidGrant(rejected);}
    }
    private OAuth2RefreshToken generateNative(OAuth2TokenContext context){var generated=delegate.generate(context);if(generated==null)return null;var authorization=context.getAuthorization();if(authorization==null||authorization.getRefreshToken()==null)return generated;
        var original=OriginalAuthenticationGrantCodec.decode(authorization.getAttribute(OriginalAuthenticationGrantCodec.ATTRIBUTE),clock.instant());
        if(!original.authorizationId().equals(authorization.getId())||original.originalRefreshGrantUntil()==null||!clock.instant().isBefore(original.originalRefreshGrantUntil()))throw new VerifiedCredentialContext.Rejected("Original refresh grant expired");
        var until=generated.getExpiresAt().isBefore(original.originalRefreshGrantUntil())?generated.getExpiresAt():original.originalRefreshGrantUntil();return new OAuth2RefreshToken(generated.getTokenValue(),generated.getIssuedAt(),until);
    }
    private static org.springframework.security.oauth2.core.OAuth2AuthenticationException invalidGrant(VerifiedCredentialContext.Rejected rejected){return new org.springframework.security.oauth2.core.OAuth2AuthenticationException(new org.springframework.security.oauth2.core.OAuth2Error(org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_GRANT,"Original native authentication grant rejected",null),rejected);}
}
