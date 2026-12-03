package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import java.time.Instant;
import java.util.Map;

public record ReserveNumberCommand(
        String ruleCode,
        String requestId,
        String businessType,
        Map<String, String> variables,
        Instant expiresAt,
        Invocation invocation) {

    public ReserveNumberCommand(String ruleCode, String requestId, String businessType,
                                Map<String, String> variables, Instant expiresAt) {
        this(ruleCode, requestId, businessType, variables, expiresAt,
                Invocation.embedded());
    }

    public ReserveNumberCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        invocation = invocation == null ? Invocation.embedded() : invocation;
    }
}
