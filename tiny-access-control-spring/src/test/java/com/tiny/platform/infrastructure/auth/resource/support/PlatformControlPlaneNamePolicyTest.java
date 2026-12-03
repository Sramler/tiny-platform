package com.tiny.platform.infrastructure.auth.resource.support;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PlatformControlPlaneNamePolicyTest {
    @Test void canonicalAndHistoricalNamesKeepTheSameRestrictiveBoundary() {
        assertTrue(PlatformControlPlaneResourcePolicy.isPlatformOnlyResource("idempotent-ops",null,null,null));
        assertTrue(PlatformControlPlaneResourcePolicy.isPlatformOnlyResource("idempotentOps",null,null,null));
        assertFalse(PlatformControlPlaneResourcePolicy.isPlatformOnlyResource("idempotent-ops-other",null,null,null));
        assertFalse(PlatformControlPlaneResourcePolicy.isPlatformOnlyResource("example",null,null,null));
    }
}
