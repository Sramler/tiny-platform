package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import java.util.Map;

public record ApproveRegulatoryActionCommand(
        long governanceRequestId, String requestId, String reversalBusinessType,
        String reversalBusinessId, Map<String, String> variables,
        Invocation invocation) { }
