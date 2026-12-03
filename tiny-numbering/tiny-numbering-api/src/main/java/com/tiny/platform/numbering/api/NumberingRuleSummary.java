package com.tiny.platform.numbering.api;

import java.time.Instant;

public record NumberingRuleSummary(
        String ruleCode, String status, Integer currentVersion,
        long lockVersion, Instant createdAt, Instant updatedAt) {
}
