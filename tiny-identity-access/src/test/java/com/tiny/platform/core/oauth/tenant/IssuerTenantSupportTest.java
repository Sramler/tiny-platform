package com.tiny.platform.core.oauth.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class IssuerTenantSupportTest {
    @Test
    void distinguishesPlatformAndTenantIssuerPaths() {
        assertEquals("platform", IssuerTenantSupport.extractIssuerKeyFromRequestPath("/platform/oauth2/authorize"));
        assertNull(IssuerTenantSupport.extractTenantCodeFromRequestPath("/platform/oauth2/authorize"));
        assertEquals("default", IssuerTenantSupport.extractTenantCodeFromRequestPath("/default/oauth2/authorize"));
        assertTrue(IssuerTenantSupport.isAuthorizationServerEndpointPath("/default/oauth2/authorize"));
    }
}
