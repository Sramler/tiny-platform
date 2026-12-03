package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;

class RoleReadHttpBindingTest {
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void bindsOnlyCanonicalReadRoutesIncludingContextPath() {
        for(String path:List.of("/sys/roles","/sys/roles/all","/sys/roles/12")) {
            var request=new MockHttpServletRequest("GET","/app"+path);request.setContextPath("/app");
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleRead").resolve(request).isPresent());
        }
        for(String path:List.of("/sys/roles/0","/sys/roles/01","/sys/roles/9223372036854775808","/sys/roles/1/users","/sys/roles/1/permissions","/sys/roles/"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleRead").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleRead").resolve(new MockHttpServletRequest("POST","/sys/roles")).isEmpty());
    }
    @Test void admissionRequiresAuthenticationAndExactManagementScope() {
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("RoleRead");var context=new RequestAuthorizationContext(new MockHttpServletRequest("GET","/sys/roles"));
        var actor=UsernamePasswordAuthenticationToken.authenticated("7",null,List.of());
        assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("PLATFORM");assertTrue(manager.authorize(()->actor,context).isGranted());
        assertFalse(manager.authorize(()->null,context).isGranted());
        TenantContext.setActiveTenantId(21L);assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);assertTrue(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeId(22L);assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("DEPT");assertFalse(manager.authorize(()->actor,context).isGranted());
    }
    @Test void bindsOnlyExplicitPermissionDeltaMethod() {
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(new MockHttpServletRequest("PATCH","/sys/roles/12/permissions")).isPresent());
        for(String method:List.of("GET","POST","PUT"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(new MockHttpServletRequest(method,"/sys/roles/12/permissions")).isEmpty());
        for(String path:List.of("/sys/roles/0/permissions","/sys/roles/01/permissions","/sys/roles/9223372036854775808/permissions"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(new MockHttpServletRequest("PATCH",path)).isEmpty());
    }
    @Test void bindingReadAndMutationAreDistinctBindings() {
        var get=new MockHttpServletRequest("GET","/sys/roles/12/permissions");
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionRead").resolve(get).isPresent());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionChange").resolve(get).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleRead").resolve(get).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RolePermissionRead").resolve(new MockHttpServletRequest("PATCH","/sys/roles/12/permissions")).isEmpty());
    }
    @Test void lifecycleBindingIsExactAndScopeAdmissionIsNotPolicyPermission() {
        var request=new MockHttpServletRequest("POST","/app/sys/roles");request.setContextPath("/app");
        assertEquals("role.create",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleDefinition").resolve(request).orElseThrow().executionPoint());
        for(String method:List.of("PUT","DELETE")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleDefinition").resolve(new MockHttpServletRequest(method,"/sys/roles/12")).isPresent());
            for(String path:List.of("/sys/roles/0","/sys/roles/01","/sys/roles/9223372036854775808","/sys/roles/12/permissions","/sys/roles/12/users"))
                assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleDefinition").resolve(new MockHttpServletRequest(method,path)).isEmpty());
        }
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleDefinition").resolve(new MockHttpServletRequest("POST","/sys/roles/12")).isEmpty());
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("RoleDefinition");var context=new RequestAuthorizationContext(request);
        var actor=UsernamePasswordAuthenticationToken.authenticated("7",null,List.of());
        assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("PLATFORM");assertTrue(manager.authorize(()->actor,context).isGranted());
        assertFalse(manager.authorize(()->null,context).isGranted());
    }
    @Test void permissionQueriesHaveExactIndependentHttpBindings() {
        for(String path:List.of("/sys/permissions","/sys/permissions/options","/sys/permissions/12","/sys/permissions/12/roles")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(new MockHttpServletRequest("GET",path)).isPresent());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(new MockHttpServletRequest("POST",path)).isEmpty());
        }
        for(String path:List.of("/sys/permissions/0","/sys/permissions/01","/sys/permissions/9223372036854775808","/sys/permissions/12/enabled"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(new MockHttpServletRequest("GET",path)).isEmpty());
        assertEquals("permission.roles.read",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(new MockHttpServletRequest("GET","/sys/permissions/12/roles")).orElseThrow().executionPoint());
    }
    @Test void permissionStatusHasAnIndependentExactWriteBinding() {
        var patch=new MockHttpServletRequest("PATCH","/sys/permissions/12/enabled");
        assertEquals("permission.status.update",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionStatus").resolve(patch).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(patch).isEmpty());
        for(String method:List.of("GET","POST","PUT"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionStatus").resolve(new MockHttpServletRequest(method,"/sys/permissions/12/enabled")).isEmpty());
        for(String path:List.of("/sys/permissions/0/enabled","/sys/permissions/01/enabled","/sys/permissions/12/roles","/sys/permissions/12/enabled/"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionStatus").resolve(new MockHttpServletRequest("PATCH",path)).isEmpty());
    }
}
