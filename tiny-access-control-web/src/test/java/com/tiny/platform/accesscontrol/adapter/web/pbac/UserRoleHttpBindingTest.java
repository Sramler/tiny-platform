package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class UserRoleHttpBindingTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void routesBindExactIntentAndRejectReplacementOrMalformedIdentifiers() {
        assertEquals("user.roles.read",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("GET","/sys/users/2/role-assignments")).orElseThrow().executionPoint());
        assertEquals("user.roles.change",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("PATCH","/sys/users/2/role-assignments")).orElseThrow().executionPoint());
        assertEquals("user.roles.candidates",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("GET","/sys/users/2/role-candidates")).orElseThrow().executionPoint());
        for(String path:java.util.List.of("/sys/users/2/users","/sys/users/0/role-assignments","/sys/users/9223372036854775808/role-assignments","/sys/users/2/role-assignments/"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("POST","/sys/users/2/role-assignments")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UserRole").resolve(new MockHttpServletRequest("PATCH","/sys/users/2/role-candidates")).isEmpty());
    }
    @Test void admissionRequiresExactTenantScopeEvenForAuthenticatedPlatformUser() {
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7",null,java.util.List.of());
        var context=new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/users/2/role-assignments"));var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("UserRole");
        TenantContext.setActiveScopeType("PLATFORM");
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(22L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
        TenantContext.setActiveScopeId(21L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->null,context)).isGranted());
        assertTrue(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,context)).isGranted());
    }
}
