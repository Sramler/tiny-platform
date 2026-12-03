package com.tiny.platform.tenantmanagement.application;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TenantUserQuotaTest {
    @Test void nullIsUnlimitedAndZeroBlocksGrowth() {
        assertTrue(TenantUserQuota.allows(null,4,1));
        assertTrue(TenantUserQuota.allows(null,Long.MAX_VALUE-1,1));
        assertFalse(TenantUserQuota.allows(0L,0,1));
    }
    @Test void finiteLimitIsInclusiveAndCannotOverflow() {
        assertTrue(TenantUserQuota.allows(5L,4,1));
        assertFalse(TenantUserQuota.allows(5L,5,1));
        assertFalse(TenantUserQuota.allows(5L,6,0));
        assertFalse(TenantUserQuota.allows(null,Long.MAX_VALUE,1));
    }
    @Test void invalidLimitsAndUsageRemainRejected() {
        assertFalse(TenantUserQuota.allows(-1L,4,1));
        assertFalse(TenantUserQuota.allows(null,-1,1));
        assertFalse(TenantUserQuota.allows(null,1,-1));
    }
}
