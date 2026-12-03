package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class RoleMemberHttpBindingTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void routesBindExactIntentAndRejectReplacementOrMalformedIdentifiers() {
        assertEquals("role.members.read",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("GET","/sys/roles/2/members")).orElseThrow().executionPoint());
        assertEquals("role.members.change",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("PATCH","/sys/roles/2/members")).orElseThrow().executionPoint());
        assertEquals("role.members.candidates",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("GET","/sys/roles/2/member-candidates")).orElseThrow().executionPoint());
        for(String path:java.util.List.of("/sys/roles/2/users","/sys/roles/0/members","/sys/roles/9223372036854775808/members","/sys/roles/2/members/"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("POST","/sys/roles/2/members")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleMember").resolve(new MockHttpServletRequest("PATCH","/sys/roles/2/member-candidates")).isEmpty());
    }
    @Test void admissionRequiresExactTenantScopeEvenForAuthenticatedPlatformUser() {
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7",null,java.util.List.of());
        var context=new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/roles/2/members"));var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("RoleMember");
        TenantContext.setActiveScopeType("PLATFORM");
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(22L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
        TenantContext.setActiveScopeId(21L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->null,context)).isGranted());
        assertTrue(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
    }
}
