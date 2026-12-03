package com.tiny.platform.tenantmanagement.infrastructure.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.tenantmanagement.application.port.TenantUsageReader;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantQuotaService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TenantQuotaServiceTest {

    private TenantRepository tenantRepository;
    private TenantUsageReader tenantUsageReader;
    private TenantQuotaService service;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(TenantRepository.class);
        tenantUsageReader = mock(TenantUsageReader.class);
        service = new TenantQuotaService(tenantRepository, tenantUsageReader);
    }

    @Test
    void resolveUsedStorageBytes_shouldComposeUsageThroughPort() {
        when(tenantUsageReader.sumRetainedContextStorageBytes(9L)).thenReturn(200L);

        assertEquals(200L, service.resolveUsedStorageBytes(9L));
    }

    @Test
    void assertCanCreateUsers_shouldRejectWhenPortReportsQuotaExceeded() {
        Tenant tenant = new Tenant();
        tenant.setId(9L);
        tenant.setMaxUsers(3);
        when(tenantRepository.findById(9L)).thenReturn(Optional.of(tenant));
        when(tenantUsageReader.countActiveUsers(9L)).thenReturn(3L);

        assertThrows(BusinessException.class, () -> service.assertCanCreateUsers(9L, 1, "create user"));
    }
    @Test
    void negativeAndZeroQuotasNeverAuthorizeAdditionalResources() {
        Tenant tenant = new Tenant(); tenant.setId(9L);
        when(tenantRepository.findById(9L)).thenReturn(Optional.of(tenant));
        for(Integer quota : new Integer[]{-1, 0}) {
            tenant.setMaxUsers(quota); tenant.setMaxStorageGb(quota);
            assertThrows(BusinessException.class, () -> service.assertCanCreateUsers(9L, 1, "create user"));
            assertThrows(BusinessException.class, () -> service.assertStorageQuotaAvailable(9L, 1L, "export"));
        }
    }

    @Test
    void nullUserLimitIsUnlimitedButStorageSemanticsStayIndependent() {
        Tenant tenant = new Tenant(); tenant.setId(9L);
        when(tenantRepository.findById(9L)).thenReturn(Optional.of(tenant));
        when(tenantUsageReader.countActiveUsers(9L)).thenReturn(4L);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> service.assertCanCreateUsers(9L,1,"create user"));
        assertThrows(BusinessException.class, () -> service.assertStorageQuotaAvailable(9L,1L,"upload"));
    }

    @Test
    void usageOverflowCannotMakeAnOverQuotaRequestAppearWithinLimit() {
        Tenant tenant = new Tenant(); tenant.setId(9L); tenant.setMaxUsers(3); tenant.setMaxStorageGb(1);
        when(tenantRepository.findById(9L)).thenReturn(Optional.of(tenant));
        when(tenantUsageReader.countActiveUsers(9L)).thenReturn(Long.MAX_VALUE);
        assertThrows(BusinessException.class, () -> service.assertCanCreateUsers(9L, 1, "create user"));
        when(tenantUsageReader.sumRetainedContextStorageBytes(9L)).thenReturn(1L);
        assertThrows(BusinessException.class, () -> service.assertStorageQuotaAvailable(9L, Long.MAX_VALUE, "export"));
    }

}
