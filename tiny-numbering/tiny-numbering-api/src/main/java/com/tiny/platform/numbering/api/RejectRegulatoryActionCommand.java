package com.tiny.platform.numbering.api;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

public record RejectRegulatoryActionCommand(
        long governanceRequestId, String reason, String requestId,
        Invocation invocation) { }
