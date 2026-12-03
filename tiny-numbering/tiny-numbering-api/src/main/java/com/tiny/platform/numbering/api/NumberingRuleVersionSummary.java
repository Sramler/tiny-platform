package com.tiny.platform.numbering.api;

import java.time.Instant;

public record NumberingRuleVersionSummary(
        int version, String status, long versionLock, String compiledPattern,
        EncodingMode encodingMode, Instant publishedAt, Instant createdAt, Instant updatedAt) {
}
