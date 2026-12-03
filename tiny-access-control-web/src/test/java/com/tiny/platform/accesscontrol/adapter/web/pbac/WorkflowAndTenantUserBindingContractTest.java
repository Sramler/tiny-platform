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

class WorkflowAndTenantUserBindingContractTest {
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void onlyBindsCanonicalUserDetailWithoutCapturingCurrentUserOrWrites() {
        var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantUser").apply(request("GET", "/sys/users/42")).orElseThrow();
        assertEquals("tenant-user.detail", invocation.executionPoint());
        assertEquals("42", invocation.resourceId());
        for (String id : List.of("current", "0", "042", "-1", "9223372036854775808", "42/avatar", "42/")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantUser").apply(request("GET", "/sys/users/" + id)).isEmpty());
        }
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantUser").apply(request("DELETE", "/sys/users/42")).isEmpty());
    }
    @Test void historyBindingsAreIndependentExactGetEndpoints() {
        for (String kind : List.of("instance", "task")) {
            assertEquals("workflow-history-"+kind+".list", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/history/"+kind+"s")).orElseThrow().executionPoint());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/history/"+kind+"s")).isEmpty());
        }
    }
    @Test void instanceListIsExactGetOnly() {
        assertEquals("workflow-instance.list", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/instances")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/instances")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/instances/")).isEmpty());
    }
    @Test void deploymentDeleteHasIndependentExactObjectBinding() {
        assertEquals("workflow-deployment.delete",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE","/process/deployment/a-1")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/deployment/a-1")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE","/process/deployment/a-1/")).isEmpty());
    }
    @Test void deploymentListUsesItsOwnExactGetBinding() {
        assertEquals("workflow-deployment.list",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/deployments")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/deployments")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/deployments/")).isEmpty());
    }
    @Test void taskListIsExactGetOnly() {
        assertEquals("workflow-task.list", com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/tasks")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/tasks")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/tasks/")).isEmpty());
    }
    @Test void taskClaimIsBoundByMethodAndExactTaskIdentity() {
        var request = request("POST", "/app/process/task/af73-9012/claim");
        request.setContextPath("/app");
        var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request).orElseThrow();
        assertEquals("workflow-task.claim", invocation.executionPoint());
        assertEquals("af73-9012", invocation.resourceId());
        var completion = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/task/af73-9012/complete")).orElseThrow();
        assertEquals("workflow-task.complete", completion.executionPoint());
        assertEquals("af73-9012", completion.resourceId());
        for (String path : List.of("/process/task/x/complete/", "/process/task/ /claim", "/process/task/x/other")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", path)).isEmpty());
        }
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/task/x/claim")).isEmpty());
    }
    @Test void instanceMutationBindingsAreExact() {
        for (String action : List.of("suspend", "activate")) {
            var invocation = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/instance/i-1/" + action)).orElseThrow();
            assertEquals("workflow-instance." + action, invocation.executionPoint());
            assertEquals("i-1", invocation.resourceId());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/instance/i-1/" + action)).isEmpty());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/instance/ /" + action)).isEmpty());
        }
        assertEquals("workflow-instance.delete",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE", "/process/instance/i-1")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/instance/i-1")).isEmpty());
        assertEquals("workflow-definition.start",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/start")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET", "/process/start")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST", "/process/start/")).isEmpty());
    }
    @Test void definitionXmlAndDeleteHaveExactIndependentBindings() {
        assertEquals("workflow-definition.read-xml",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/definition/a:1:123/xml")).orElseThrow().executionPoint());
        assertEquals("workflow-definition.delete",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE","/process/definition/a:1:123")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE","/process/definition/a/xml")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/definition/a")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/definition/ /xml")).isEmpty());
    }
    @Test void admissionRequiresAnAuthenticatedConsistentTenantContext() {
        var manager = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        var context = new RequestAuthorizationContext(request("GET", "/sys/users/42"));
        var actor = new UsernamePasswordAuthenticationToken("actor", "unused", List.of());
        assertFalse(manager.authorize(() -> actor, context).isGranted());
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(7L);
        TenantContext.setActiveScopeId(7L);
        assertTrue(manager.authorize(() -> actor, context).isGranted());
        TenantContext.setActiveScopeId(8L);
        assertFalse(manager.authorize(() -> actor, context).isGranted());
        TenantContext.setActiveScopeId(7L);
        TenantContext.setActiveScopeType("PLATFORM");
        assertFalse(manager.authorize(() -> actor, context).isGranted());
        TenantContext.setActiveScopeType("TENANT");
        assertFalse(manager.authorize(() -> null, context).isGranted());
        var anonymous = new AnonymousAuthenticationToken("key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertFalse(manager.authorize(() -> anonymous, context).isGranted());
    }
    @Test void platformAdmissionIsLimitedToContentCreationAndConsistentScope() {
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        var actor=new UsernamePasswordAuthenticationToken("actor","unused",List.of());
        TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);
        var create=new RequestAuthorizationContext(request("POST","/process/deploy"));
        assertTrue(manager.authorize(()->actor,create).isGranted());
        assertFalse(manager.authorize(()->actor,new RequestAuthorizationContext(request("GET","/process/deployments"))).isGranted());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/deploy-with-info")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/deploy/")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/deploy")).isEmpty());
        TenantContext.setActiveTenantId(1L);
        assertFalse(manager.authorize(()->actor,create).isGranted());
    }
    @Test void modelMutationsHaveExactRoutesAndPlatformAdmission() {
        assertEquals("workflow-model.deploy",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/models/12/deploy")).orElseThrow().executionPoint());
        assertEquals("workflow-model.create",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/models")).orElseThrow().executionPoint());
        assertEquals("workflow-model.update",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PUT","/process/models/12")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("PUT","/process/models/12/validate")).isEmpty());
        assertEquals("workflow-model.delete",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE","/process/models/12")).orElseThrow().executionPoint());
        assertEquals("workflow-model.validate",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/models/12/validate")).orElseThrow().executionPoint());
        for(String path:List.of("/process/models/0","/process/models/012","/process/models/9223372036854775808","/process/models/12/")) {
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("DELETE",path)).isEmpty());
        }
        assertEquals("workflow-model.read-content",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/models/12")).orElseThrow().executionPoint());
        TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);
        var actor=new UsernamePasswordAuthenticationToken("actor","unused",List.of());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(()->actor,
            new RequestAuthorizationContext(request("POST","/process/models/12/validate"))).isGranted());
    }
    @Test void contentToolsHaveIndependentExactBindings() {
        assertEquals("workflow-content.validate",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/validate")).orElseThrow().executionPoint());
        assertEquals("workflow-content.normalize",com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/fix-validation-errors")).orElseThrow().executionPoint());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/validate")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/validate/")).isEmpty());
    }
    @Test void engineInfoIsPlatformOnlyAndRetiredTenantRoutesHaveNoPbacAlias() {
        var context=new RequestAuthorizationContext(request("GET","/process/engine/info"));
        var actor=new UsernamePasswordAuthenticationToken("actor","unused",List.of());var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(1L);TenantContext.setActiveScopeId(1L);
        assertFalse(manager.authorize(()->actor,context).isGranted());
        TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);
        assertTrue(manager.authorize(()->actor,context).isGranted());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("POST","/process/tenant")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request("GET","/process/tenants")).isEmpty());
    }
    private static MockHttpServletRequest request(String method, String path) {
        return new MockHttpServletRequest(method, path);
    }
}
