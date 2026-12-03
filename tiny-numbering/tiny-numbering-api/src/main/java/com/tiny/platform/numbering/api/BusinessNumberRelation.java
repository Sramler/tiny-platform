package com.tiny.platform.numbering.api;

import java.time.Instant;

public record BusinessNumberRelation(
        String id, BusinessNumberRelationType relationType,
        String sourceType, String sourceId, String targetType, String targetId,
        String metadataJson, String requestId, Instant createdAt) { }
