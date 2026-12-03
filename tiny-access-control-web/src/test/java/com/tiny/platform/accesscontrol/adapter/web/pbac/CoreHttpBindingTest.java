package com.tiny.platform.accesscontrol.adapter.web.pbac;

import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT;

import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class CoreHttpBindingTest {
    @Test void validatesEveryCompositeIdAndPreservesResourceOrder() {
        var bindings = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("GrantCondition");
        var request = new MockHttpServletRequest("PUT", "/app/sys/roles/12/permission-grants/9223372036854775807");
        request.setContextPath("/app");
        assertEquals("12:9223372036854775807", bindings.resolve(request).orElseThrow().resourceId());
        for (String id : List.of("0", "01", "-1", "9223372036854775808", "1%2f2", "1;extra")) {
            assertTrue(bindings.resolve(new MockHttpServletRequest("GET", "/sys/roles/12/permission-grants/" + id)).isEmpty());
            assertTrue(bindings.resolve(new MockHttpServletRequest("GET", "/sys/roles/" + id + "/permission-grants/12")).isEmpty());
        }
    }

    @Test void rejectsMethodPathAliasesAndMalformedDeclarations() {
        var bindings = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("RoleDefinition");
        for (String path : List.of("/prefix/sys/roles", "/sys/roles/", "/sys/roles?x=1", "/sys/roles/1/extra")) {
            assertTrue(bindings.resolve(new MockHttpServletRequest("POST", path)).isEmpty());
        }
        assertTrue(bindings.resolve(new MockHttpServletRequest("GET", "/sys/roles")).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Binding(List.of(
                new TinyAuthorizationManager.Route("probe", "GET", "/same", java.util.Map.of(), "one", "one", "scope", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY), new TinyAuthorizationManager.Route("probe", "GET", "/same", java.util.Map.of(), "two", "two", "scope", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY))));
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Route("probe", "GET", "/no-id", java.util.Map.of("id", TinyAuthorizationManager.VariableType.POSITIVE_LONG), "read", "read", "{id}", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY));
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Route("probe", "GET", "/{id}", java.util.Map.of(), "read", "read", "scope", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY));
    }
}
