package com.tiny.platform.accesscontrol.adapter.web.pbac;

import static org.junit.jupiter.api.Assertions.*;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

class HttpAuthorizationTest {
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void exactScopeMatrixDoesNotTrustRoleAuthoritiesOrMismatchedIds() {
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        var context = new RequestAuthorizationContext(new MockHttpServletRequest("POST", "/sys/roles"));
        for (var scope : TinyAuthorizationManager.Scope.values()) {
            var manager = TinyAuthorizationManager.fromRoutes(List.of(new TinyAuthorizationManager.Route("probe", "POST", "/sys/roles", java.util.Map.of(), "role.create", "role.create", "scope", scope, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY)), java.time.Clock.systemUTC());
            TenantContext.clear();
            assertFalse(manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveScopeType("PLATFORM");
            assertEquals(scope != TinyAuthorizationManager.Scope.TENANT,
                    manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveTenantId(3L);
            assertFalse(manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveScopeType("TENANT");
            TenantContext.setActiveScopeId(3L);
            assertEquals(scope != TinyAuthorizationManager.Scope.PLATFORM,
                    manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveScopeId(4L);
            assertFalse(manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveTenantId(0L);
            TenantContext.setActiveScopeId(0L);
            assertFalse(manager.authorize(() -> actor, context).isGranted());
            TenantContext.setActiveScopeType("GLOBAL");
            assertFalse(manager.authorize(() -> actor, context).isGranted());
        }
    }

    @Test void directManagerInvocationStillRequiresExactBindingAndAuthenticatedActor() {
        var manager = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("RoleDefinition");
        TenantContext.setActiveScopeType("PLATFORM");
        var context = new RequestAuthorizationContext(new MockHttpServletRequest("POST", "/sys/roles"));
        assertFalse(manager.authorize(() -> null, context).isGranted());
        assertFalse(manager.authorize(() -> UsernamePasswordAuthenticationToken.unauthenticated("7", "ignored"), context).isGranted());
        assertFalse(manager.authorize(() -> new AnonymousAuthenticationToken("key", "anonymous",
                List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))), context).isGranted());
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        assertFalse(manager.authorize(() -> actor,
                new RequestAuthorizationContext(new MockHttpServletRequest("POST", "/unknown"))).isGranted());
    }

    @Test void platformPolicyPublicationRejectsMalformedPlatformScope() {
        var manager = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("PolicyPublication");
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        var context = new RequestAuthorizationContext(new MockHttpServletRequest("GET", "/platform/policies/proposals"));
        TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(() -> actor, context).isGranted());
        TenantContext.setActiveScopeId(8L);
        assertFalse(manager.authorize(() -> actor, context).isGranted());
    }
}
