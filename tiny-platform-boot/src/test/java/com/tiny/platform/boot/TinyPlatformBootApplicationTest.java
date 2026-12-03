package com.tiny.platform.boot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;

class TinyPlatformBootApplicationTest {

    @Test
    void exposesTheTargetRuntimeEntryPoint() throws NoSuchMethodException {
        assertNotNull(TinyPlatformBootApplication.class.getMethod("main", String[].class));
        assertTrue(TinyPlatformBootApplication.class.isAnnotationPresent(SpringBootApplication.class));
    }

    @Test
    void doesNotRequireALegacyConfigurationExclusion() {
        ComponentScan scan = TinyPlatformBootApplication.class.getAnnotation(ComponentScan.class);
        assertNotNull(scan);
        assertFalse(java.util.Arrays.stream(scan.excludeFilters())
                .flatMap(filter -> java.util.Arrays.stream(filter.pattern()))
                .anyMatch(pattern -> pattern.contains("OauthServerApplication")));
    }
}
