package com.tiny.platform.numbering.core;

public record SequenceScope(
        String tenantId,
        String namespace,
        String sequenceKey,
        String periodKey,
        String partitionKey) {
}
