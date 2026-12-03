package com.tiny.platform.numbering.api;

import java.time.Instant;

public record NumberAllocationRecord(
        long allocationId, String ruleCode, int ruleVersion, String documentNumber,
        long sequenceValue, String periodKey, String partitionKey, String sourceType,
        String status, String businessType, String businessId, String requestId,
        String callEntry, String actorId, String correlationId, String nodeId, Instant createdAt,
        Instant boundAt, Instant terminalAt, String terminalReason) {
}
