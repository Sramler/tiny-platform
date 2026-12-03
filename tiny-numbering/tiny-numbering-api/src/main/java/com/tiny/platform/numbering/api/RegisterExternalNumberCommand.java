package com.tiny.platform.numbering.api;

import java.util.Map;

public record RegisterExternalNumberCommand(
        String aggregateType, String aggregateId, String externalSystem,
        String externalType, String externalNumber, Map<String, String> metadata,
        String requestId) { }
