package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import java.util.Map;

public record PostRegulatoryNumberCommand(
        String ruleCode, String requestId, String ledgerBook, String fiscalPeriod,
        String businessType, String businessId, Map<String, String> variables,
        Invocation invocation) { }
