package com.tiny.platform.core.oauth.config;

import org.springframework.core.convert.converter.Converter;
import org.springframework.lang.NonNull;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import com.tiny.platform.identityaccess.application.model.BusinessAuthorities;
import com.tiny.platform.core.oauth.security.NativeAccessTokenAudience;
import java.time.Clock;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/** Adapts signed business authorities, OAuth scopes and verified factor evidence to Spring Security. */
public class TinyPlatformJwtGrantedAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {
    private final Clock clock;
    public TinyPlatformJwtGrantedAuthoritiesConverter(Clock clock){this.clock=java.util.Objects.requireNonNull(clock);}
    private final JwtGrantedAuthoritiesConverter scopeConverter = new JwtGrantedAuthoritiesConverter();

    @Override
    public Collection<GrantedAuthority> convert(@NonNull Jwt jwt) {
        validateTokenAudience(jwt);
        Set<GrantedAuthority> result = new LinkedHashSet<>(scopeConverter.convert(jwt));
        BusinessAuthorities.fromSignedClaims(jwt.getClaims()).stream()
            .map(SimpleGrantedAuthority::new).forEach(result::add);
        Long subject = stableSubject(jwt.getClaim("userId"));
        if (subject != null) {
            var decoded = JwtVerifiedFactors.decode(jwt.getClaim(JwtVerifiedFactors.CLAIM), clock.instant(), jwt.getIssuedAt());
            result.addAll(com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.authorities(decoded, subject));
        }
        return result;
    }

    private static void validateTokenAudience(Jwt jwt) {
        // This issuer's OIDC ID tokens carry azp. They are only consumed by the RP.
        if (jwt.getClaims().containsKey("azp")) {
            throw new InvalidBearerTokenException("An ID token cannot authenticate a resource request");
        }
        if (!NativeAccessTokenAudience.isFor(jwt, NativeAccessTokenAudience.PLATFORM)) {
            throw new InvalidBearerTokenException("Access token type or audience does not identify the platform resource");
        }
    }

    private static Long stableSubject(Object value) {
        String text = value instanceof String string ? string : value instanceof Number number ? number.toString() : null;
        if (text == null || !text.matches("[1-9][0-9]{0,18}")) return null;
        try { return Long.parseLong(text); } catch (NumberFormatException malformed) { return null; }
    }
}
