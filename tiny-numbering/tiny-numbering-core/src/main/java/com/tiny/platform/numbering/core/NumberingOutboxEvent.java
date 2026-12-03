package com.tiny.platform.numbering.core;

import java.time.Instant;

public record NumberingOutboxEvent(String id, String tenantId, String eventType,
        String aggregateType, String aggregateId, String payloadJson, String requestId,
        int attempts, Instant occurredAt) { }
