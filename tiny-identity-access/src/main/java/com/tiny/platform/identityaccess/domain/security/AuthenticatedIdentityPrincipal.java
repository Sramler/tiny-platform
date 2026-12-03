package com.tiny.platform.identityaccess.domain.security;

/** Minimal authenticated identity snapshot exposed to cross-context infrastructure. */
public interface AuthenticatedIdentityPrincipal {
    Long getUserId();

    Long getActiveTenantId();
}
