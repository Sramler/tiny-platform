package com.tiny.platform.numbering.api;

public record GeneratedNumber(
        long allocationId,
        String value,
        long sequence,
        String periodKey,
        String partitionKey,
        int ruleVersion) {
}
