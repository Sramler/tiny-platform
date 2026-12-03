package com.tiny.platform.numbering.api;

import java.util.List;

public record StructuredNumberingRuleVersion(
        String ruleCode,
        int version,
        long lockVersion,
        long versionLock,
        String status,
        String compiledPattern,
        EncodingMode encodingMode,
        DuplicatePolicy duplicatePolicy,
        GapPolicy gapPolicy,
        NumberSynchronizationPolicy synchronizationPolicy,
        boolean identifier,
        String resetCycle,
        String timezone,
        long initialValue,
        int step,
        Long maxValue,
        List<NumberingElementDefinition> elements) {

    public StructuredNumberingRuleVersion {
        elements = elements == null ? List.of() : List.copyOf(elements);
    }
}
