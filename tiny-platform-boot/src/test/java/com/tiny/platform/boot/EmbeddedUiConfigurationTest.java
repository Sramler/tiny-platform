package com.tiny.platform.boot;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class EmbeddedUiConfigurationTest {
    @Test void servesOnlySafeStaticAssetsAndDocumentNavigations() {
        assertEquals("static/index.html", resolve("GET", "/index.html", null, null, null));
        assertNull(resolve("GET", "/dist/index.html", "document", "navigate", "text/html"));
        assertNull(resolve("POST", "/index.html", "document", "navigate", "text/html"));
        assertEquals("static/index.html", resolve("GET", "/login", "document", "navigate", "text/html"));
        assertEquals("static/index.html", resolve("HEAD", "/platform/tenants", null, null, "text/html"));
        assertEquals("static/assets/app.js", resolve("GET", "/assets/app.js", "script", null, "*/*"));
        assertNull(resolve("POST", "/platform/tenants", "document", "navigate", "text/html"));
        assertNull(resolve("GET", "/platform/tenants", "empty", "cors", "text/html"));
        assertNull(resolve("GET", "/platform/tenants", null, null, "application/json"));
        assertNull(resolve("GET", "/sys/users/current", "document", "navigate", "text/html"));
        assertNull(resolve("GET", "/platform/tenants/1/export", "document", "navigate", "text/html"));
        assertNull(resolve("GET", "/assets/../keys/private.pem", null, null, "*/*"));
        assertNull(resolve("GET", "/assets/%2e%2e/private.pem", null, null, "*/*"));
        assertNull(resolve("GET", "/user.json", null, null, "*/*"));
    }

    @Test void redirectsOnlyBrowserSafeMethodsFromLoginProcessingUrl() {
        assertEquals("/login", EmbeddedUiConfiguration.pageRedirect("GET", "/auth/login"));
        assertEquals("/login", EmbeddedUiConfiguration.pageRedirect("HEAD", "/auth/login"));
        assertNull(EmbeddedUiConfiguration.pageRedirect("POST", "/auth/login"));
        assertNull(EmbeddedUiConfiguration.pageRedirect("GET", "/auth/logout"));
    }

    private String resolve(String method, String path, String dest, String mode, String accept) {
        return EmbeddedUiConfiguration.resourcePath(method, path, dest, mode, accept);
    }
}
