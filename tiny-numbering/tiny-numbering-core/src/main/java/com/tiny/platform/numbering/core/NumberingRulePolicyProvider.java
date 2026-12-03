package com.tiny.platform.numbering.core;

public interface NumberingRulePolicyProvider {
    RuntimeNumberingPolicy getRequired(String tenantId, String ruleCode);
}
