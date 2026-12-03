package com.tiny.platform.workflow.api;

import java.util.Map;

/** Domain owner validates and returns the complete canonical immutable native payload. */
public interface WorkflowAssetPayloadValidator {
    String assetType();
    Map<String,Object> validate(String stableKey,Map<String,Object> payload);
}
