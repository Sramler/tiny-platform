package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PolicyPublicationHttpBindingTest {
    private static final String BASE = "/platform/policies/proposals";
    private static final String ID = "00000000-0000-0000-0000-000000000001";
    private MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path); request.setServletPath(path); return request;
    }
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void resolvesOnlyDeclaredMethodsAndCanonicalIdentities() {
        assertEquals("policy-release.read", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("GET", BASE)).orElseThrow().executionPoint());
        assertEquals("policy-release.propose", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("POST", BASE)).orElseThrow().executionPoint());
        assertEquals(ID, com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("GET", BASE + "/" + ID)).orElseThrow().resourceId());
        assertEquals("policy-release.approve", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("POST", BASE + "/" + ID + "/approve")).orElseThrow().executionPoint());
        for (String path : List.of(BASE + "/", BASE + "/1", BASE + "/" + ID + "/approve/", BASE + "/" + ID + "/cancel")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("POST", path)).isEmpty());
        }
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("DELETE", BASE + "/" + ID)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request("GET", BASE + "/" + ID + "/approve")).isEmpty());
    }
    @Test void stripsOnlyTheActualServletContext() {
        var request = new MockHttpServletRequest("GET", "/app" + BASE);
        request.setContextPath("/app");
        assertEquals("policy-release.read", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PolicyPublication").resolve(request).orElseThrow().executionPoint());
    }
    @Test void httpAdmissionRequiresAuthenticatedPlatformScope() {
        var manager = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("PolicyPublication");
        var context = new RequestAuthorizationContext(request("GET", BASE));
        var actor = UsernamePasswordAuthenticationToken.authenticated("actor", null, List.of());
        TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveTenantId(1L); TenantContext.setActiveScopeId(1L);
        assertFalse(manager.authorize(() -> actor, context).isGranted());
        TenantContext.clear(); TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(() -> actor, context).isGranted());
        assertFalse(manager.authorize(() -> null, context).isGranted());
    }
}
