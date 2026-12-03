package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class NativeHttpPathContractTest {
    private record Endpoint(String method, String path, Function<HttpServletRequest, Optional<Invocation>> resolver) {}
    private static final List<Endpoint> ID_ENDPOINTS = List.of(
            new Endpoint("GET", "/sys/users/{id}/avatar", HttpResourceBindingFixture.binding("NativeAvatar")::resolve),
            new Endpoint("GET", "/sys/users/{id}/profile", HttpResourceBindingFixture.binding("NativeIdentity")::resolve),
            new Endpoint("GET", "/platform/identities/{id}", HttpResourceBindingFixture.binding("NativeIdentity")::resolve),
            new Endpoint("GET", "/demo/export-usage/{id}", HttpResourceBindingFixture.binding("NativeDemoUsage")::resolve),
            new Endpoint("GET", "/platform/tenant-baselines/{id}", HttpResourceBindingFixture.binding("TenantBaselineSelection")::resolve),
            new Endpoint("GET", "/sys/tenants/{id}/platform-template/diff", HttpResourceBindingFixture.binding("TenantNativeEntry")::resolve));

    @Test void platformCreationKeepsAuthenticationCheckAndTypedScope() {
        var request = new MockHttpServletRequest("POST", "/platform/user-provisions");
        var binding = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(request).orElseThrow();
        assertEquals(TinyAuthorizationManager.Scope.PLATFORM, binding.scope());
        assertEquals("identity.platform.provision", binding.invocation().executionPoint());
        assertEquals(binding.invocation(), com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request).orElseThrow());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(new MockHttpServletRequest("PUT", "/platform/user-provisions")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(new MockHttpServletRequest("POST", "/platform/user-provisions/")).isEmpty());
        assertInstanceOf(TinyAuthorizationManager.class, com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("NativeIdentity"));
    }

    @AfterEach void clear() { TenantContext.clear(); }

    @Test void allNativeResolversUseTheSameApplicationRelativePathWithOrWithoutServletPath() {
        var endpoints = new java.util.ArrayList<>(ID_ENDPOINTS);
        endpoints.add(new Endpoint("POST", "/export/prepare/sync", HttpResourceBindingFixture.binding("NativeExport")::resolve));
        endpoints.add(new Endpoint("POST", "/self/identity/totp/enrollments", HttpResourceBindingFixture.binding("NativeIdentity")::resolve));
        endpoints.add(new Endpoint("POST", "/sys/users/current/avatar/prepare", HttpResourceBindingFixture.binding("NativeAvatar")::resolve));
        endpoints.add(new Endpoint("POST", "/sys/tenants/precheck", HttpResourceBindingFixture.binding("TenantNativeEntry")::resolve));
        for (String scope : List.of("PLATFORM", "TENANT")) {
            TenantContext.setActiveScopeType(scope);
            for (var endpoint : endpoints) {
                String path = endpoint.path().replace("{id}", "42");
                var expected = endpoint.resolver().apply(new MockHttpServletRequest(endpoint.method(), path));
                assertTrue(expected.isPresent(), path);
                var contextual = new MockHttpServletRequest(endpoint.method(), "/app" + path);
                contextual.setContextPath("/app");
                assertEquals(expected, endpoint.resolver().apply(contextual), path);
                contextual.setServletPath(path);
                assertEquals(expected, endpoint.resolver().apply(contextual), path);
            }
        }
    }

    @Test void rejectsNonCanonicalAndOverflowIdsButPreservesTheMaximumLong() {
        for (var endpoint : ID_ENDPOINTS) {
            for (String invalid : List.of("0", "01", "-1", "9223372036854775808", "999999999999999999999999", "1%2f2", "1;extra")) {
                var request = new MockHttpServletRequest(endpoint.method(), endpoint.path().replace("{id}", invalid));
                assertTrue(endpoint.resolver().apply(request).isEmpty(), request.getRequestURI());
            }
            var request = new MockHttpServletRequest(endpoint.method(), endpoint.path().replace("{id}", "9223372036854775807"));
            assertEquals("9223372036854775807", endpoint.resolver().apply(request).orElseThrow().resourceId());
        }
    }

    @Test void retainsUuidAndMethodConstraintsForExportAndTotp() {
        String uuid = "12345678-1234-1234-1234-123456789abc";
        var download = new MockHttpServletRequest("GET", "/app/export/task/" + uuid + "/download");
        download.setContextPath("/app");
        assertEquals(uuid, com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeExport").resolve(download).orElseThrow().resourceId());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeExport").resolve(new MockHttpServletRequest("POST", "/export/task/" + uuid + "/download")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeExport").resolve(new MockHttpServletRequest("GET", "/export/task/42/download")).isEmpty());
        var activate = new MockHttpServletRequest("POST", "/app/self/identity/totp/enrollments/" + uuid + "/activate");
        activate.setContextPath("/app");
        assertEquals("self", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(activate).orElseThrow().resourceId());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(new MockHttpServletRequest("POST", "/self/identity/totp/enrollments/42/activate")).isEmpty());
    }
}
