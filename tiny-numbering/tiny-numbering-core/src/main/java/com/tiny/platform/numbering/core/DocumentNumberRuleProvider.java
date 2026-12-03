package com.tiny.platform.numbering.core;

public interface DocumentNumberRuleProvider {

    DocumentNumberRule getRequired(String tenantId, String ruleCode);
}
