package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class RoleNavigationGrantHttpBindingTest {
    @AfterEach void clear() {TenantContext.clear();}
    @Test void exactReadAndWriteRoutesReuseExistingRoleAuthorizationAdmission() {
        var read=new MockHttpServletRequest("GET","/app/sys/roles/12/navigation-grants");read.setContextPath("/app");
        assertEquals("role.permissions.read",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionRead").resolve(read).orElseThrow().executionPoint());
        var write=new MockHttpServletRequest("PUT","/sys/roles/12/navigation-grants");
        assertEquals("role.permissions.change",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(write).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(read).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionRead").resolve(write).isEmpty());
        for(String method:List.of("POST","PATCH","DELETE")) {
            var request=new MockHttpServletRequest(method,"/sys/roles/12/navigation-grants");
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(request).isEmpty());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionRead").resolve(request).isEmpty());
        }
        for(String id:List.of("0","01","-1","9223372036854775808"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(new MockHttpServletRequest("PUT","/sys/roles/"+id+"/navigation-grants")).isEmpty());
    }
    @Test void admissionStillRejectsAnonymousAndMismatchedScope() {
        var context=new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/roles/12/navigation-grants"));
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("RolePermissionRead");
        var actor=UsernamePasswordAuthenticationToken.authenticated("7",null,List.of());
        assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("PLATFORM");
        assertTrue(manager.authorize(()->actor,context).isGranted());
        assertFalse(manager.authorize(()->null,context).isGranted());
        TenantContext.setActiveTenantId(2L);
        assertFalse(manager.authorize(()->actor,context).isGranted());
    }
}
