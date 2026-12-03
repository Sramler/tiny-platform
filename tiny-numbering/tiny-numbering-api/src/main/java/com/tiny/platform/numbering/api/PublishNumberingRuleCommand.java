package com.tiny.platform.numbering.api;

public record PublishNumberingRuleCommand(
        String ruleCode,
        int version,
        long expectedLockVersion) {
}
