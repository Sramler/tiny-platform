package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeTenantProvisionQuotaTest {
    @Test void absentLimitDoesNotPreventProvisioning() { assertDoesNotThrow(()->JdbcNativeTenantIdentityProvisioning.requireUserCapacity(null,4)); }
    @Test void fullNegativeAndMalformedQuotaAreBusinessStateFailures() {
        for(Object maximum:new Object[]{0,-1,4L,"5"})
            assertThrows(BusinessException.class,()->JdbcNativeTenantIdentityProvisioning.requireUserCapacity(maximum,4));
    }
    @Test void lastSlotAndLargeCountsAreCheckedWithoutOverflow() {
        assertDoesNotThrow(()->JdbcNativeTenantIdentityProvisioning.requireUserCapacity(5,4));
        assertThrows(BusinessException.class,()->JdbcNativeTenantIdentityProvisioning.requireUserCapacity(5,Long.MAX_VALUE));
    }
}
