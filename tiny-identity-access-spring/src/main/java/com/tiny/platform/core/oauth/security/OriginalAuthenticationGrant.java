package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** Stored only inside the server-owned OAuth authorization; rotated refresh tokens cannot extend the original grant. */
public record OriginalAuthenticationGrant(String authorizationId,VerifiedCredentialContext.Snapshot originalAuthentication,
        Instant firstRefreshIssuedAt,Instant originalRefreshGrantUntil) implements Serializable {
    public OriginalAuthenticationGrant {
        Objects.requireNonNull(originalAuthentication);
        if(authorizationId==null||!authorizationId.matches("[A-Za-z0-9_-]{1,100}"))throw new IllegalArgumentException("Stable original server grant ID required");
        if(originalAuthentication.kind()!=VerifiedCredentialContext.Kind.REQUEST||(firstRefreshIssuedAt==null)!=(originalRefreshGrantUntil==null)
                ||firstRefreshIssuedAt!=null&&!originalRefreshGrantUntil.isAfter(firstRefreshIssuedAt))throw new IllegalArgumentException("Immutable finite original authorization grant required");
    }
}
