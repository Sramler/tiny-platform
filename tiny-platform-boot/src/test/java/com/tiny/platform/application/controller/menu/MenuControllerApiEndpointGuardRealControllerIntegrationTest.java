package com.tiny.platform.application.controller.menu;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MenuControllerApiEndpointGuardRealControllerIntegrationTest {
    @Test void managementDoesNotRetainLegacyMethodGuardsOrCachedMutationResults() {
        for(var method:MenuController.class.getDeclaredMethods()) {
            assertNull(method.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class));
            assertNull(method.getAnnotation(com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent.class));
        }
    }
}
