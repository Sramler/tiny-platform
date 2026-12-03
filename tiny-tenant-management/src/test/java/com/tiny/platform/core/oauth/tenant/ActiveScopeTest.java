package com.tiny.platform.core.oauth.tenant;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ActiveScopeTest {
    @Test void normalizesAndEnforcesScopeIdentity() {
        ActiveScope platform = ActiveScope.of(" platform ", 9L);
        assertTrue(platform.isPlatform());
        assertNull(platform.scopeId());
        assertTrue(ActiveScope.of("org", 8L).isOrgOrDept());
        assertNull(ActiveScope.of("tenant", -1L).scopeId());
        assertNull(ActiveScope.normalizeScopeType("unknown"));
    }
}
