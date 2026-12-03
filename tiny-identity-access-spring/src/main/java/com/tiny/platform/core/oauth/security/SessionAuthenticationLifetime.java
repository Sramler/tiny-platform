package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.AuthenticationLifetime;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** Immutable absolute login lifetime plus the server Session idle deadline. */
public final class SessionAuthenticationLifetime {
    private static final String ATTRIBUTE=SessionAuthenticationLifetime.class.getName()+".ORIGINAL";
    private SessionAuthenticationLifetime() {}
    private record Original(Instant authenticatedAt,Instant absoluteExpiresAt) implements Serializable{}
    /** Call only after real provider authentication, when creating/installing a new authenticated Session. */
    public static Instant installVerifiedLogin(HttpSession session,Instant verifiedAt,Instant absoluteExpiresAt,Instant now){
        Objects.requireNonNull(session);Objects.requireNonNull(verifiedAt);Objects.requireNonNull(absoluteExpiresAt);
        synchronized(session){
            if(session.getAttribute(ATTRIBUTE)!=null)throw new IllegalStateException("Existing authentication lifetime cannot be silently renewed");
            Instant until=AuthenticationLifetime.session(now,verifiedAt,Instant.ofEpochMilli(session.getLastAccessedTime()),session.getMaxInactiveInterval(),absoluteExpiresAt);
            session.setAttribute(ATTRIBUTE,new Original(verifiedAt,absoluteExpiresAt));return until;
        }
    }
    public static Instant currentDeadline(HttpSession session,Instant now){
        Objects.requireNonNull(session);Objects.requireNonNull(now);
        Object value=session.getAttribute(ATTRIBUTE);
        if(!(value instanceof Original original))throw new IllegalStateException("Original server authentication lifetime missing");
        return AuthenticationLifetime.session(now,original.authenticatedAt(),Instant.ofEpochMilli(session.getLastAccessedTime()),session.getMaxInactiveInterval(),original.absoluteExpiresAt());
    }
    /** Logout removes lifetime; security reset still requires original strong-state admission rather than installing a replacement. */
    public static void clear(HttpSession session){if(session!=null)session.removeAttribute(ATTRIBUTE);}
}
