package com.tiny.platform.boot;

import com.tiny.platform.core.oauth.interceptor.HttpAuditIdentityResolver;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.stereotype.Component;

/** Connects the audit port to Identity and Tenant runtime facts without depending on the OAuth host. */
@Component
public class HttpAuditIdentityResolverAdapter implements HttpAuditIdentityResolver {
    @Override
    public String currentIssuer() {
        AuthorizationServerContext context = AuthorizationServerContextHolder.getContext();
        return context == null ? null : context.getIssuer();
    }

    @Override
    public String currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        Long userId = CurrentSubjectIdentity.resolveUserId(authentication);
        return userId == null ? null : userId.toString();
    }

    @Override
    public Long currentActiveTenantId() {
        return ActiveTenantResponseSupport.resolveActiveTenantId(
                SecurityContextHolder.getContext().getAuthentication());
    }
}
