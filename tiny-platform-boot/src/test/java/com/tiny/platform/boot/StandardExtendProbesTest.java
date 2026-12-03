package com.tiny.platform.boot;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class StandardExtendProbesTest {
    @Test void exposesOnlySafeExactProbePaths() {
        assertEquals(200, StandardExtendProbes.status("GET", "/livez", true, false));
        assertEquals(503, StandardExtendProbes.status("GET", "/readyz", true, false));
        assertEquals(200, StandardExtendProbes.status("HEAD", "/readyz", true, true));
        assertEquals(503, StandardExtendProbes.status("GET", "/livez", false, true));
        for (String path : new String[] {"/livez", "/readyz"}) {
            assertEquals(0, StandardExtendProbes.status("POST", path, true, true));
            assertEquals(0, StandardExtendProbes.status("GET", path + "/details", true, true));
        }
        assertEquals(0, StandardExtendProbes.status("GET", "/actuator", true, true));
        assertEquals(0, StandardExtendProbes.status("GET", "/sys/users/current", true, true));
    }
}
