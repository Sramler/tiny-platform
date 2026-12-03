package com.tiny.platform.numbering.api;

public record ReleaseNumberCommand(
        long allocationId,
        String reason,
        String requestId) {
}
