package com.tiny.platform.application.config;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NumberingTenantConfigurationTest {

    private final CurrentTenantProvider provider =
            new NumberingTenantConfiguration().numberingCurrentTenantProvider();

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void resolvesOnlyTheTrustedActiveTenant() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(42L);
        assertEquals("42", provider.requiredTenantId());
    }

    @Test
    void rejectsMissingOrPlatformScope() {
        assertThrows(IllegalStateException.class, provider::requiredTenantId);

        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        TenantContext.setActiveTenantId(42L);
        assertThrows(IllegalStateException.class, provider::requiredTenantId);
    }
}
