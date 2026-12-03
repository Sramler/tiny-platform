package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.util.Optional;

public interface ScheduledRulePublicationStore {
    long schedule(String tenantId, String ruleCode, int version,
                  long expectedLockVersion, Instant publishAt, Instant now);
    Optional<ScheduledPublication> claimDue(Instant now, Instant leaseUntil);
    void complete(ScheduledPublication task, Instant now);
    void fail(ScheduledPublication task, String error, Instant now);
}
