package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationAuditRetentionHttpBindingTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void matchesOnlyExactDeleteRouteIncludingServletContext() {
        var request=new MockHttpServletRequest("DELETE","/sys/audit/authorization/purge");
        assertEquals("authorization-audit.purge",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRetention").resolve(request).orElseThrow().executionPoint());
        for(String path:java.util.List.of("/sys/audit/authorization/purge/","/sys/audit/authorization/purge-all","/sys/audit/authentication/purge"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRetention").resolve(new MockHttpServletRequest("DELETE",path)).isEmpty());
        request.setMethod("GET");assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRetention").resolve(request).isEmpty());
        request=new MockHttpServletRequest("DELETE","/app/sys/audit/authorization/purge");request.setContextPath("/app");
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("AuthorizationAuditRetention").resolve(request).isPresent());
    }
    @Test void retentionRequiresItsExactDomainAndNeverDerivesPermissionFromReadRoutes() {
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("AuthorizationAuditRetention");
        var actor=UsernamePasswordAuthenticationToken.authenticated("7",null,java.util.List.of());
        var platform=new RequestAuthorizationContext(new MockHttpServletRequest("DELETE","/platform/audit/authorization/purge"));
        var tenant=new RequestAuthorizationContext(new MockHttpServletRequest("DELETE","/sys/audit/authorization/purge"));
        TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(()->actor,platform).isGranted());
        assertFalse(manager.authorize(()->actor,tenant).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        assertTrue(manager.authorize(()->actor,tenant).isGranted());
        assertFalse(manager.authorize(()->actor,platform).isGranted());
        assertFalse(manager.authorize(()->null,tenant).isGranted());
        assertFalse(manager.authorize(()->actor,new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/audit/authorization"))).isGranted());
        TenantContext.setActiveScopeId(22L);
        assertFalse(manager.authorize(()->actor,tenant).isGranted());
    }
}
