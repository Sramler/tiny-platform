package com.tiny.platform.numbering.api;

import java.time.Instant;

public record ExternalNumberMapping(
        String id, String aggregateType, String aggregateId, String externalSystem,
        String externalType, String externalNumber, String metadataJson,
        String requestId, Instant createdAt) { }
