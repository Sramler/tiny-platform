package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class PlatformGovernanceBindingContractTest {
    @Test void catalogHasExactIndependentReadBinding() {
        assertEquals("platform-role-catalog.read",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/roles/options")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/platform/roles/options")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/roles/options/")).isEmpty());
        var auth=new UsernamePasswordAuthenticationToken("user","unused",List.of());
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        var context=new RequestAuthorizationContext(request("GET","/platform/roles/options"));
        assertFalse(manager.authorize(()->auth,context).isGranted());TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(()->auth,context).isGranted());
    }
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void platformUserReadsAreExactAndSeparatedFromWrites() {
        assertEquals("platform-user.list",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/users")).orElseThrow().executionPoint());
        assertEquals("platform-user.detail",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/users/9")).orElseThrow().executionPoint());
        assertEquals("platform-user.roles",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/users/9/roles")).orElseThrow().executionPoint());
        for(String path:List.of("/platform/users/0","/platform/users/09","/platform/users/9223372036854775808","/platform/users/9/roles/"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PUT","/platform/users/9/roles")).isEmpty());
    }
    @Test void profileMutationsHaveExactCurrentMetadataBindings() {
        assertEquals("platform-user.profile.create",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/platform/users")).orElseThrow().executionPoint());
        assertEquals("platform-user.profile.status",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PATCH","/platform/users/9/status")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PATCH","/platform/users/09/status")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/platform/users/9/status")).isEmpty());
    }
    @Test void roleDeltaHasOnlyExactPatchAndPrecheckBindings() {
        assertEquals("platform-user.roles.change",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PATCH","/platform/users/9/roles")).orElseThrow().executionPoint());
        assertEquals("platform-user.roles.precheck",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/platform/users/9/roles/precheck")).orElseThrow().executionPoint());
        for(String id:List.of("0","09","-1","9223372036854775808"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PATCH","/platform/users/"+id+"/roles")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PUT","/platform/users/9/roles")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PATCH","/platform/users/9/roles/precheck")).isEmpty());
    }
    @Test void bindsQueueReadAndSubmission() {
        assertEquals("role-approval.precheck", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/platform/role-assignment-requests/precheck")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/platform/role-assignment-requests/precheck")).isEmpty());
        var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/platform/role-assignment-requests")).orElseThrow();
        assertEquals("role-approval.list", invocation.executionPoint()); assertEquals("platform", invocation.resourceId());
        assertEquals("role-approval.submit", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/platform/role-assignment-requests")).orElseThrow().executionPoint());
    }
    @Test void bindsDetailToTheSameQueryContractWithCanonicalIdentity() {
        var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/platform/role-assignment-requests/9")).orElseThrow();
        assertEquals("role-approval.detail", invocation.executionPoint());
        assertEquals("9", invocation.resourceId());
        for (String id : List.of("0", "-1", "09", "9223372036854775808", "a")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/platform/role-assignment-requests/" + id)).isEmpty());
        }
    }
    @Test void bindsEveryMutationToItsCodeOwnedOperation() {
        for (String verb : List.of("approve", "reject", "cancel")) {
            var request = request("POST", "/platform/role-assignment-requests/9/" + verb);
            var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request).orElseThrow();
            assertEquals("role-approval." + verb, invocation.executionPoint());
            assertEquals("9", invocation.resourceId());
        }
    }
    @Test void rejectsNonCanonicalIdsAndUnboundRoutes() {
        for (String id : List.of("0", "-1", "09", "9223372036854775808", "a")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/platform/role-assignment-requests/" + id + "/approve")).isEmpty());
        }
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/platform/role-assignment-requests/9/approve")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/platform/role-assignment-requests/9/approve/")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/platform/role-assignment-requests/9/submit")).isEmpty());
    }
    @Test void resolvesContextPathWithoutChangingObjectIdentity() {
        var request = request("POST", "/app/platform/role-assignment-requests/9/cancel");
        request.setContextPath("/app");
        assertEquals("9", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request).orElseThrow().resourceId());
    }
    @Test void admissionRequiresAuthenticatedPlatformScopeButDoesNotAuthorizeByCachedAuthority() {
        var manager = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        var context = new RequestAuthorizationContext(request("POST", "/platform/role-assignment-requests/9/approve"));
        var authenticated = new UsernamePasswordAuthenticationToken("user", "unused", List.of());
        assertFalse(manager.authorize(() -> authenticated, context).isGranted());
        TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(() -> authenticated, context).isGranted());
        assertFalse(manager.authorize(() -> null, context).isGranted());
        var anonymous = new AnonymousAuthenticationToken("key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertFalse(manager.authorize(() -> anonymous, context).isGranted());
        assertFalse(manager.authorize(() -> authenticated, new RequestAuthorizationContext(request("GET", context.getRequest().getRequestURI()))).isGranted());
    }
    private static MockHttpServletRequest request(String method, String uri) { return new MockHttpServletRequest(method, uri); }
}
