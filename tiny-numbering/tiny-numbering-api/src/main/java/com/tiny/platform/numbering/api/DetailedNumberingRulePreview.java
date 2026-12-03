package com.tiny.platform.numbering.api;

import java.time.Instant;
import java.util.List;

public record DetailedNumberingRulePreview(
        String value,
        String compiledPattern,
        long sampleSequence,
        Instant at,
        String timezone,
        int length,
        List<String> missingVariables,
        List<NumberingElementPreview> elements) {

    public DetailedNumberingRulePreview {
        missingVariables = List.copyOf(missingVariables);
        elements = List.copyOf(elements);
    }
}
