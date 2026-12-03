package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import java.util.Map;

public record GenerateNumberCommand(
        String ruleCode,
        String requestId,
        String businessType,
        String businessId,
        Map<String, String> variables,
        Invocation invocation) {

    public GenerateNumberCommand(String ruleCode, String requestId, String businessType,
                                 String businessId, Map<String, String> variables) {
        this(ruleCode, requestId, businessType, businessId, variables,
                Invocation.embedded());
    }

    public GenerateNumberCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        invocation = invocation == null ? Invocation.embedded() : invocation;
    }
}
