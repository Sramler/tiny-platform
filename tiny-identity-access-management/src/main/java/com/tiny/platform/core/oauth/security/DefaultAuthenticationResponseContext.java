package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.tenant.ActiveScope;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Resolves one identity/scope response context, retaining the Session/Bearer version rules. */
@Component
public final class DefaultAuthenticationResponseContext implements AuthenticationResponseContext {
    private final PermissionVersionService versions;
    public DefaultAuthenticationResponseContext(PermissionVersionService versions) { this.versions = versions; }
    @Override public Snapshot read(Authentication authentication) {
        Long actor = CurrentSubjectIdentity.resolveUserId(authentication);
        if (actor == null || actor <= 0) throw new AccessDeniedException("Stable navigation actor required");
        Long tenant = ActiveTenantResponseSupport.resolveActiveTenantId(authentication);
        ActiveScope scope = ActiveTenantResponseSupport.resolveActiveScopeFromRequestContext();
        String type = scope != null && scope.scopeType() != null ? scope.scopeType()
            : TenantContext.isPlatformScope() ? TenantContextContract.SCOPE_TYPE_PLATFORM : TenantContextContract.SCOPE_TYPE_TENANT;
        Long scopeId = scope != null ? scope.scopeId() : tenant;
        if (TenantContextContract.SCOPE_TYPE_PLATFORM.equals(type)) scopeId = null;
        String version = CurrentActorResolver.resolvePermissionsVersionForResponse(authentication, tenant, type, scopeId, versions);
        return new Snapshot(actor, tenant, type, scopeId, version);
    }
}
