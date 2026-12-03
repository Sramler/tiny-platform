package com.tiny.platform.numbering.api;

public record VoidNumberCommand(
        long allocationId,
        String reason,
        String requestId) {
}
