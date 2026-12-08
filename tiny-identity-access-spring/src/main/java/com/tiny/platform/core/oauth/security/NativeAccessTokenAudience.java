package com.tiny.platform.core.oauth.security;

import java.util.List;
import org.springframework.security.oauth2.jwt.Jwt;

/** Resource identifiers for native user JWTs, distinct from registered OAuth client identifiers. */
public final class NativeAccessTokenAudience {
    public static final String PLATFORM = "urn:tiny-platform:resource:platform-api";
    public static final String NUMBERING = "urn:tiny-platform:resource:numbering-api";
    public static final String JWT_TYPE = "at+jwt";
    public static final String RESOURCE_PARAMETER = "resource";

    private NativeAccessTokenAudience() {}

    public static boolean isSupported(Object resource) {
        return PLATFORM.equals(resource) || NUMBERING.equals(resource);
    }

    public static boolean isFor(Jwt jwt, String resource) {
        Object type = jwt.getHeaders().get("typ");
        return type instanceof String value
                && (JWT_TYPE.equalsIgnoreCase(value) || ("application/" + JWT_TYPE).equalsIgnoreCase(value))
                && List.of(resource).equals(jwt.getAudience());
    }
}
