package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.mock.web.MockHttpServletRequest;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationAuditReadHttpBindingTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void exactRoutesSelectDistinctDomainExecutionPoints() {
        for(String prefix:java.util.List.of("/sys","/platform"))for(String suffix:java.util.List.of("","/summary","/export","/by-event-type","/by-user/10")) {
            var invocation=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRead").resolve(new MockHttpServletRequest("GET",prefix+"/audit/authorization"+suffix)).orElseThrow();
            assertTrue(invocation.executionPoint().startsWith(prefix.equals("/sys")?"tenant-":"platform-"));
        }
        for(String suffix:java.util.List.of("/","/unknown","/by-user/0","/by-user/9223372036854775808","/by-user/1/"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRead").resolve(new MockHttpServletRequest("GET","/platform/audit/authorization"+suffix)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRead").resolve(new MockHttpServletRequest("POST","/platform/audit/authorization")).isEmpty());
        assertEquals("10",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRead").resolve(new MockHttpServletRequest("GET","/platform/audit/authorization/by-user/10")).orElseThrow().resourceId());
    }
    @Test void admissionRejectsWrongHttpDomainEvenForAuthenticatedSubject() {
        var auth=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7",null,java.util.List.of());
        TenantContext.setActiveScopeType("PLATFORM");
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("AuthorizationAuditRead");
        assertTrue(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authorization")))).isGranted());
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/audit/authorization")))).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        assertFalse(((org.springframework.security.authorization.AuthorizationDecision)manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authorization")))).isGranted());
        for(String suffix:java.util.List.of("","/summary","/export","/by-event-type","/by-user/10")) {
            assertTrue(manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/audit/authorization"+suffix))).isGranted());
            assertFalse(manager.authorize(()->auth,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/platform/audit/authorization"+suffix))).isGranted());
        }
    }
}
