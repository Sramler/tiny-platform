package com.tiny.platform.numbering.api;

public record BindNumberCommand(
        long allocationId,
        String businessType,
        String businessId,
        String requestId) {
}
