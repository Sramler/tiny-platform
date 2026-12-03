package com.tiny.platform.workforce.api;

import java.time.Instant;

public record PositionContract(Long id, Long tenantId, Long unitId, String code, String name,
                               String category, String level, boolean managerial, Integer headcountLimit,
                               Instant effectiveFrom, Instant effectiveTo, WorkforceStatus status, long version) {
    public PositionContract {
        if (code == null || code.isBlank()) throw new IllegalArgumentException("position code must not be blank");
        if (headcountLimit != null && headcountLimit < 0) throw new IllegalArgumentException("headcountLimit must be non-negative");
    }
}
