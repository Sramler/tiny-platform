package com.tiny.platform.application.oauth.workflow;

import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.identityaccess.application.model.IdentityRoles;
import org.camunda.bpm.engine.IdentityService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;

@Component
@ConditionalOnBean(IdentityService.class)
public class CamundaIdentityBridgeFilter extends OncePerRequestFilter {

    private final IdentityService identityService;
    private final TenantResolver tenantResolver;

    public CamundaIdentityBridgeFilter(IdentityService identityService, TenantResolver tenantResolver) {
        this.identityService = identityService;
        this.tenantResolver = tenantResolver;
    }

    @Override
    protected void doFilterInternal(@org.springframework.lang.NonNull HttpServletRequest request,
                                    @org.springframework.lang.NonNull HttpServletResponse response,
                                    @org.springframework.lang.NonNull FilterChain filterChain)
            throws ServletException, IOException {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                String userId = CurrentActorResolver.resolveActorName(auth);
                List<String> groups = resolveRoleCodes(auth).stream()
                        .map(a -> a.replaceFirst("^ROLE_", ""))
                        .distinct().toList();
                List<String> tenants = tenantResolver.resolveTenantIds(request, auth);
                if (!tenants.isEmpty()) {
                    TenantContext.setCurrentTenant(tenants.get(0));
                }
                identityService.setAuthentication(userId, groups, tenants);
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            identityService.clearAuthentication();
        }
    }

    private List<String> resolveRoleCodes(Authentication auth) {
        if (auth instanceof JwtAuthenticationToken bearer) {
            return IdentityRoles.fromSignedClaims(bearer.getToken().getClaims());
        }
        var user = CurrentActorResolver.resolveSecurityUser(auth);
        return user == null ? List.of() : IdentityRoles.fromRoleCodes(user.getRoleCodes());
    }
}
