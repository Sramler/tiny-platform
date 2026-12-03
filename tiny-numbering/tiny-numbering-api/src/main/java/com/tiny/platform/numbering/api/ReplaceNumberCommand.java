package com.tiny.platform.numbering.api;

import java.util.Map;

public record ReplaceNumberCommand(
        long originalAllocationId,
        String ruleCode,
        String requestId,
        String reason,
        Map<String, String> variables) {

    public ReplaceNumberCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
    }
}
