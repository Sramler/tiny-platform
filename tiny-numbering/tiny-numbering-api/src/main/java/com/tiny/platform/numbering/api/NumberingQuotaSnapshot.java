package com.tiny.platform.numbering.api;

import java.time.YearMonth;

public record NumberingQuotaSnapshot(
        String tenantId, String planCode, int ruleLimit, long monthlyAllocationLimit,
        long ruleUsage, long monthlyAllocationUsage, YearMonth usageMonth) {

    public boolean ruleLimitExceeded() {
        return ruleLimit >= 0 && ruleUsage >= ruleLimit;
    }

    public boolean allocationLimitExceeded() {
        return monthlyAllocationLimit >= 0 && monthlyAllocationUsage >= monthlyAllocationLimit;
    }
}
