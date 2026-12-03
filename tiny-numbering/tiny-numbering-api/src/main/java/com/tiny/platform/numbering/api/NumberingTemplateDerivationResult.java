package com.tiny.platform.numbering.api;

import java.util.List;

public record NumberingTemplateDerivationResult(String tenantId, int derivedRules, List<String> ruleCodes) {
    public NumberingTemplateDerivationResult { ruleCodes = List.copyOf(ruleCodes); }
}
