package com.tiny.platform.numbering.core;

import java.time.Instant;

public interface NumberingQuotaGuard {
    void assertCanCreateRule(String tenantId, String ruleCode, Instant now);
    void consumeAllocation(String tenantId, Instant now);

    static NumberingQuotaGuard unlimited() {
        return new NumberingQuotaGuard() {
            @Override public void assertCanCreateRule(String tenantId, String ruleCode, Instant now) { }
            @Override public void consumeAllocation(String tenantId, Instant now) { }
        };
    }
}
