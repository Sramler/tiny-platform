package com.tiny.platform.numbering.api;

public record UpdateStructuredNumberingRuleDraftCommand(
        String ruleCode,
        int version,
        long expectedVersionLock,
        SaveStructuredNumberingRuleDraftCommand definition) {
}
