package com.tiny.platform.numbering.api;

import java.time.Instant;
import java.util.Map;

public record PreviewNumberingRuleCommand(
        String ruleCode,
        int version,
        long sampleSequence,
        Map<String, String> variables,
        Instant at) {

    public PreviewNumberingRuleCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
    }
}
