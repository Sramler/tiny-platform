package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Shared subject identity resolution for HTTP and internal application execution. */
public final class CurrentSubjectIdentity {
    private CurrentSubjectIdentity() {}
    public static Long resolveUserId(Authentication authentication) {
        if (authentication == null) { return null; }
        if (authentication instanceof JwtAuthenticationToken jwt) {
            Object raw = jwt.getToken().getClaims().get("userId");
            if (raw == null) { return null; }
            try {
                long id = Long.parseLong(raw.toString().trim());
                return id > 0 ? id : null;
            } catch (NumberFormatException invalid) { return null; }
        }
        SecurityUser user = authentication.getPrincipal() instanceof SecurityUser principal ? principal
            : authentication.getDetails() instanceof SecurityUser details ? details : null;
        return user != null && user.getUserId() != null && user.getUserId() > 0 ? user.getUserId() : null;
    }
}
