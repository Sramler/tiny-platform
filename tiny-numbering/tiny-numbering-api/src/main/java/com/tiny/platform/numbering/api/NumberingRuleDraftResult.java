package com.tiny.platform.numbering.api;

public record NumberingRuleDraftResult(
        String ruleCode,
        int version,
        long lockVersion) {
}
