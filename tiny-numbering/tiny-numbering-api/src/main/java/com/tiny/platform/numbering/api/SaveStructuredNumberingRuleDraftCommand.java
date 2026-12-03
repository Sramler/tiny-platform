package com.tiny.platform.numbering.api;

import java.util.List;

public record SaveStructuredNumberingRuleDraftCommand(
        String ruleCode, EncodingMode encodingMode, DuplicatePolicy duplicatePolicy,
        GapPolicy gapPolicy, NumberSynchronizationPolicy synchronizationPolicy,
        boolean identifier, String resetCycle, String timezone, long initialValue,
        int step, Long maxValue, List<NumberingElementDefinition> elements) {

    public SaveStructuredNumberingRuleDraftCommand {
        elements = elements == null ? List.of() : List.copyOf(elements);
    }
}
