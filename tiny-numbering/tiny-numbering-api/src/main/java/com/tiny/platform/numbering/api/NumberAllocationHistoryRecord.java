package com.tiny.platform.numbering.api;

import java.time.Instant;

public record NumberAllocationHistoryRecord(
        long historyId, long allocationId, String sourceStatus, String targetStatus,
        String requestId, String reason, Instant createdAt) {
}
