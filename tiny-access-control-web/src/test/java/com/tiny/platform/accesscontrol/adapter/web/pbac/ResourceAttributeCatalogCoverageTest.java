package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

/** Every production binding exposes exactly the attributes used by its resolver. */
class ResourceAttributeCatalogCoverageTest {
    @AfterEach void clearScope() { TenantContext.clear(); }

    @Test void everyStandardBindingHasExecutableResourceAttributes() {
        var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        for (var binding : catalog.bindings()) {
            assertFalse(binding.routes().isEmpty(), binding.id());
            var projection = new TinyAuthorizationManager.Binding(binding.routes());
            for (var route : binding.routes()) {
                assertEquals(binding.id(), route.bindingId());
                String path = route.template();
                for (var variable : route.variables().entrySet()) {
                    String sample = switch (variable.getValue()) {
                        case POSITIVE_LONG, POSITIVE_INT -> "17";
                        case UUID -> "12345678-1234-1234-1234-123456789abc";
                        default -> "sample";
                    };
                    path = path.replace("{" + variable.getKey() + "}", sample);
                }
                for (String scope : List.of("TENANT", "PLATFORM")) {
                    TenantContext.setActiveScopeType(scope);
                    var request = new MockHttpServletRequest(route.method(), path);
                    var projected = projection.resolve(request);
                    assertTrue(projected.isPresent(), binding.id() + " " + path);
                    assertEquals(projected, binding.apply(request), binding.id() + " " + path);
                    assertEquals(projected, catalog.resolve(request), binding.id() + " " + path);
                    assertEquals(List.of(binding.id()), catalog.registeredBindingIds(request), path);
                }
            }
        }
    }
}
