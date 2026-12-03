package com.tiny.platform.numbering.api;

import java.time.Instant;

public record ScheduleRulePublicationCommand(
        String ruleCode, int version, long expectedLockVersion, Instant publishAt) {
}
