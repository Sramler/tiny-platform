package com.tiny.platform.numbering.api;

import java.util.Map;

public record LinkBusinessNumberCommand(
        BusinessNumberRelationType relationType,
        String sourceType, String sourceId, String targetType, String targetId,
        Map<String, String> metadata, String requestId) { }
