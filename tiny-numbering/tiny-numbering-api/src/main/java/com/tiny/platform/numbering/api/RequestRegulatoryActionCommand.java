package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

public record RequestRegulatoryActionCommand(
        long ledgerEntryId, RegulatoryActionType actionType, String reason,
        String requestId, Invocation invocation) { }
