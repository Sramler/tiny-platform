package com.tiny.platform.accesscontrol.adapter.web.pbac;
import java.util.Set;

import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Fixed cross-layer contract: HTTP admission is not a declaration of every command's final checks. */
class ResourceOperationLinkageTest {
    @Test void hostOperationLinksCoverEveryDeclaredExecutionPoint() {
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var unresolved = new TreeSet<String>();
        int linked = 0;
        for (var route : HttpResourceBindingFixture.routes()) {
            for (String scope : List.of("TENANT", "PLATFORM")) {
                if (!route.scope().name().equals("PLATFORM_OR_TENANT") && !route.scope().name().equals(scope)) continue;
                String point = scope.equals("TENANT") ? route.tenantExecutionPoint() : route.platformExecutionPoint();
                try { registry.requireExecutionPoint(point); linked++; }
                catch (IllegalArgumentException absent) { unresolved.add(scope + " " + route.method() + " " + route.template() + " -> " + point); }
            }
        }
        assertTrue(unresolved.isEmpty(), "Every deployed HTTP execution point must belong to an installed business contract: " + unresolved);
        assertTrue(linked > 0);
        assertEquals(406, HttpResourceBindingFixture.routes().size());
        assertEquals(56, HttpResourceBindingFixture.routes().stream().map(TinyAuthorizationManager.Route::bindingId).distinct().count());
    }

    @Test void sharedPointsRetainExplicitScopeWhileScopedOperationsRemainDistinct() {
        var permission = route("GET", "/sys/permissions/{id1}");
        assertEquals("permission.detail", permission.tenantExecutionPoint());
        assertEquals(permission.tenantExecutionPoint(), permission.platformExecutionPoint());
        assertEquals(TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT, permission.scope());
        var lifecycle = route("POST", "/sys/tenants/{id}/freeze");
        assertEquals(lifecycle.tenantExecutionPoint(), lifecycle.platformExecutionPoint());
        assertEquals(TinyAuthorizationManager.Scope.PLATFORM, lifecycle.scope());
        var dispatch = route("POST", "/scheduling/task/{task}/trigger");
        assertEquals("tenant.scheduling.task.execute", dispatch.tenantExecutionPoint());
        assertEquals("platform.scheduling.task.execute", dispatch.platformExecutionPoint());
        assertNotEquals(dispatch.tenantExecutionPoint(), dispatch.platformExecutionPoint());
    }

    @Test void internalTechnicalActionsRemainRegisteredWithoutHttpCarriers() {
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var httpPoints = new TreeSet<String>();
        HttpResourceBindingFixture.routes().forEach(route -> httpPoints.add(route.tenantExecutionPoint()));
        HttpResourceBindingFixture.routes().forEach(route -> httpPoints.add(route.platformExecutionPoint()));
        for (boolean platform : List.of(false, true)) {
            for (String verb : List.of("fail", "expire", "retire", "cleanup")) {
                String point = ("export.technical."+((platform)?"platform":"tenant")+"."+(verb));
                assertEquals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|retire" -> Set.of("export.technical.tenant.retire"); case "false|cleanup" -> Set.of("export.technical.tenant.cleanup"); case "false|expire" -> Set.of("export.technical.tenant.expire"); case "false|fail" -> Set.of("export.technical.tenant.fail"); case "true|retire" -> Set.of("export.technical.platform.retire"); case "true|cleanup" -> Set.of("export.technical.platform.cleanup"); case "true|expire" -> Set.of("export.technical.platform.expire"); case "true|fail" -> Set.of("export.technical.platform.fail"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()), registry.requireExecutionPoint(point).action());
                assertFalse(httpPoints.contains(point), "Service-only lifecycle must not create an HTTP capability");
            }
        }
    }

    private TinyAuthorizationManager.Route route(String method, String path) {
        return HttpResourceBindingFixture.routes().stream().filter(route -> route.method().equals(method) && route.template().equals(path)).findFirst().orElseThrow();
    }
}
