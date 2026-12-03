package com.tiny.platform.numbering.api;

public record RuleLifecycleCommand(
        String ruleCode, int version, long expectedLockVersion, String reason) {
}
