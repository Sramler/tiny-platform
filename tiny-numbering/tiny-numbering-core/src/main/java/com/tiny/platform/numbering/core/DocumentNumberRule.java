package com.tiny.platform.numbering.core;

import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;

public record DocumentNumberRule(
        String tenantId,
        String ruleCode,
        int version,
        String pattern,
        ResetCycle resetCycle,
        ZoneId zoneId,
        long initialValue,
        int step,
        Long maxValue,
        Set<String> allowedVariables,
        boolean enabled) {

    public DocumentNumberRule {
        // null tenantId denotes a platform template; runtime allocation always requires a tenant.
        Objects.requireNonNull(ruleCode, "ruleCode");
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(resetCycle, "resetCycle");
        Objects.requireNonNull(zoneId, "zoneId");
        allowedVariables = allowedVariables == null ? Set.of() : Set.copyOf(allowedVariables);
        if (version < 1 || initialValue < 0 || step < 1) {
            throw new IllegalArgumentException("invalid rule sequence configuration");
        }
    }
}
