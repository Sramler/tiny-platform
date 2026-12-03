package com.tiny.platform.accesscontrol.adapter.web.pbac;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.TENANT;

class TenantMembershipDeclarationTest {
    @Test void preservesLifecycleTargetsAndTenantScopeUnderContextPath() {
        for (String verb : List.of("suspend", "resume", "remove")) {
            var request = new MockHttpServletRequest("POST", "/app/sys/tenant-memberships/17/" + verb);
            request.setContextPath("/app");
            var result = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantMembership").resolveBinding(request).orElseThrow();
            assertEquals(TENANT, result.scope());
            assertEquals("17", result.invocation().resourceId());
            var batch = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantMembership").resolve(new MockHttpServletRequest("POST", "/sys/tenant-memberships/batch/" + verb)).orElseThrow();
            assertEquals(result.invocation().executionPoint(), batch.executionPoint());
            assertEquals("batch", batch.resourceId());
        }
    }
    @Test void rejectsAliasesOverflowAndWrongMethods() {
        for (String id : List.of("0", "01", "-1", "9223372036854775808", "1%2f2", "1;extra")) {
            assertFalse(TinyAuthorizationManager.VariableType.POSITIVE_LONG.accepts(id));
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantMembership").resolve(new MockHttpServletRequest("POST", "/sys/tenant-memberships/" + id + "/suspend")).isEmpty());
        }
        assertTrue(TinyAuthorizationManager.VariableType.POSITIVE_LONG.accepts("9223372036854775807"));
        assertFalse(TinyAuthorizationManager.VariableType.POSITIVE_LONG.accepts(null));
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantMembership").resolve(new MockHttpServletRequest("GET", "/sys/tenant-memberships/17/suspend")).isEmpty());
    }
}
