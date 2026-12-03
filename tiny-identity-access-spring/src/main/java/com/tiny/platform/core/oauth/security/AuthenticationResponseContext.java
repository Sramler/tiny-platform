package com.tiny.platform.core.oauth.security;

import org.springframework.security.core.Authentication;

/** Identity and active-scope metadata for one response; never a business authorization result. */
public interface AuthenticationResponseContext {
    Snapshot read(Authentication authentication);
    record Snapshot(long actorId, Long activeTenantId, String scopeType, Long scopeId, String permissionsVersion) {}
}
