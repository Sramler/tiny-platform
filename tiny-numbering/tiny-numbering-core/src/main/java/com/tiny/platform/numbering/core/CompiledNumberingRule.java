package com.tiny.platform.numbering.core;

import java.util.Set;

public record CompiledNumberingRule(String pattern, Set<String> allowedVariables) {
    public CompiledNumberingRule {
        allowedVariables = Set.copyOf(allowedVariables);
    }
}
