package com.tiny.platform.numbering.api;

import java.time.Instant;

public record SequenceStateRecord(
        long stateId, String namespace, String ruleCode, String periodKey,
        String partitionKey, long currentValue, long version, Instant updatedAt) {
}
