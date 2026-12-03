package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

public record RegisterManualNumberCommand(
        String ruleCode, String requestId, String businessType,
        String businessId, String number, String reason,
        Invocation invocation) {
    public RegisterManualNumberCommand(String ruleCode, String requestId, String businessType,
                                       String businessId, String number, String reason) {
        this(ruleCode, requestId, businessType, businessId, number, reason,
                Invocation.embedded());
    }

    public RegisterManualNumberCommand {
        invocation = invocation == null ? Invocation.embedded() : invocation;
    }
}
