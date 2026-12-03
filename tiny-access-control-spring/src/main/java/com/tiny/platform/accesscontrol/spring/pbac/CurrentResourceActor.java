package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Current request identity and exact owner scope, not an authorization decision or cached evidence. */
public record CurrentResourceActor(Authentication authentication, Long actor, Long tenant, PolicyModel.Scope scope) {
    public static CurrentResourceActor require(String rejectionMessage) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return validate(authentication, CurrentSubjectIdentity.resolveUserId(authentication),
                TenantContext.getActiveScopeType(), TenantContext.getActiveTenantId(),
                TenantContext.getActiveScopeId(), ActiveTenantResponseSupport.resolveActiveTenantId(authentication),
                rejectionMessage);
    }

    static CurrentResourceActor validate(Authentication authentication, Long actor, String scopeType,
            Long tenant, Long scopeId, Long resolvedTenant, String rejectionMessage) {
        boolean platform = "PLATFORM".equals(scopeType) && tenant == null && scopeId == null && resolvedTenant == null;
        boolean scoped = "TENANT".equals(scopeType) && tenant != null && tenant > 0
                && tenant.equals(scopeId) && tenant.equals(resolvedTenant);
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken || actor == null || actor <= 0
                || (!platform && !scoped)) throw new AccessDeniedException(rejectionMessage);
        return new CurrentResourceActor(authentication, actor, tenant,
                new PolicyModel.Scope(platform ? PolicyModel.ScopeKind.PLATFORM : PolicyModel.ScopeKind.TENANT,
                        platform ? "platform" : tenant.toString()));
    }

    public boolean platform() { return scope.kind() == PolicyModel.ScopeKind.PLATFORM; }
}
