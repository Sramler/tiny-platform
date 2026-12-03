package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class ModuleBindingOwnershipTest {
    record Route(String method, String path, String owner) {}
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void subdomainsHaveExactlyOneOwnerAndReuseTheSameAdmissionImplementation() {
        for (var route : List.of(
                new Route("GET", "/sys/users/42", "TenantUser"),
                new Route("GET", "/process/models", "Workflow"),
                new Route("POST", "/process/task/t-1/complete", "Workflow"),
                new Route("GET", "/platform/users/42", "PlatformUser"),
                new Route("PATCH", "/platform/users/42/roles", "PlatformUser"),
                new Route("POST", "/platform/role-assignment-requests/42/approve", "RoleApproval"),
                new Route("GET", "/platform/roles/options", "RoleApproval"),
                new Route("GET", "/platform/tenants/3/users/42", "TenantGovernance"),
                new Route("POST", "/sys/tenants/3/freeze", "TenantGovernance"))) {
            var request = new MockHttpServletRequest(route.method(), route.path());
            var matches = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.bindings().stream()
                    .filter(binding -> binding.apply(request).isPresent()).toList();
            assertEquals(List.of(route.owner()), matches.stream().map(TinyAuthorizationManager.Binding::id).toList(), route.path());
            assertInstanceOf(TinyAuthorizationManager.class, HttpResourceBindingFixture.STANDARD);
        }
    }

    @Test void tenantAndPlatformBoundariesRemainIndependentOfAuthenticationAuthorities() {
        var actor = UsernamePasswordAuthenticationToken.authenticated("actor", null, List.of());
        for (boolean platform : List.of(true, false)) {
            TenantContext.clear();
            TenantContext.setActiveScopeType(platform ? "PLATFORM" : "TENANT");
            TenantContext.setActiveTenantId(platform ? null : 3L);
            TenantContext.setActiveScopeId(platform ? null : 3L);
            for (String path : List.of("/platform/users", "/platform/role-assignment-requests", "/sys/tenants", "/process/engine/info")) {
                assertEquals(platform, com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                        new RequestAuthorizationContext(new MockHttpServletRequest("GET", path))).isGranted(), path);
            }
            for (String path : List.of("/sys/users", "/process/deployments")) {
                assertEquals(!platform, com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                        new RequestAuthorizationContext(new MockHttpServletRequest("GET", path))).isGranted(), path);
            }
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                    new RequestAuthorizationContext(new MockHttpServletRequest("GET", "/process/models"))).isGranted());
        }
    }

    @Test void stewardshipKeepsBothTargetIdsAndContextPathWithoutCrossDomainFallback() {
        var request = new MockHttpServletRequest("GET", "/app/platform/tenants/3/users/42");
        request.setContextPath("/app");
        assertEquals("3:42", HttpResourceBindingFixture.binding("TenantGovernance").resolve(request).orElseThrow().resourceId());
        assertTrue(HttpResourceBindingFixture.binding("RoleApproval").resolve(request).isEmpty());
        assertTrue(HttpResourceBindingFixture.binding("PlatformUser").resolve(request).isEmpty());
        assertTrue(HttpResourceBindingFixture.binding("Workflow").resolve(request).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantUser").apply(request).isEmpty());
        assertTrue(HttpResourceBindingFixture.binding("TenantGovernance").resolve(new MockHttpServletRequest("GET",
                "/platform/tenants/9223372036854775808/users/42")).isEmpty());
    }
}
