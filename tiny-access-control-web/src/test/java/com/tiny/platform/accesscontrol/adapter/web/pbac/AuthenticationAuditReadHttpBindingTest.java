package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.mock.web.MockHttpServletRequest;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class AuthenticationAuditReadHttpBindingTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void exactRoutesSelectDistinctDomainExecutionPoints() {
        assertEquals("self-authentication-audit.list",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthenticationAuditRead").resolve(new MockHttpServletRequest("GET","/sys/users/current/login-history")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthenticationAuditRead").resolve(new MockHttpServletRequest("POST","/sys/users/current/login-history")).isEmpty());
        for(String prefix:java.util.List.of("/sys","/platform"))for(String suffix:java.util.List.of("","/summary","/export")) {
            var invocation=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthenticationAuditRead").resolve(new MockHttpServletRequest("GET",prefix+"/audit/authentication"+suffix)).orElseThrow();
            assertTrue(invocation.executionPoint().startsWith(prefix.equals("/sys")?"tenant-":"platform-"));
        }
        for(String suffix:java.util.List.of("/","/unknown","/by-user/0","/by-user/9223372036854775808","/by-user/1/"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthenticationAuditRead").resolve(new MockHttpServletRequest("GET","/platform/audit/authentication"+suffix)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthenticationAuditRead").resolve(new MockHttpServletRequest("POST","/platform/audit/authentication")).isEmpty());
    }
    @Test void admissionRejectsWrongHttpDomainEvenForAuthenticatedSubject() {
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7",null,java.util.List.of());
        TenantContext.setActiveScopeType("PLATFORM");
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("AuthenticationAuditRead");
        assertTrue(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/users/current/login-history")))).isGranted());
        assertTrue(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authentication")))).isGranted());
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/audit/authentication")))).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authentication")))).isGranted());
        assertTrue(manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/users/current/login-history"))).isGranted());
        for(String suffix:java.util.List.of("","/summary","/export")) {
            assertTrue(manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/audit/authentication"+suffix))).isGranted());
            assertFalse(manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authentication"+suffix))).isGranted());
        }
    }
}
