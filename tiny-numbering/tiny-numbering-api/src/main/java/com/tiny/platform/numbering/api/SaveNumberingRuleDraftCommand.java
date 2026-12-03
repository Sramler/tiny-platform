package com.tiny.platform.numbering.api;

import java.util.Set;

public record SaveNumberingRuleDraftCommand(
        String ruleCode,
        String pattern,
        String resetCycle,
        String timezone,
        long initialValue,
        int step,
        Long maxValue,
        Set<String> allowedVariables) {

    public SaveNumberingRuleDraftCommand {
        allowedVariables = allowedVariables == null ? Set.of() : Set.copyOf(allowedVariables);
    }
}
