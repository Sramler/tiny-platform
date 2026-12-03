package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

public final class PeriodKeyResolver {

    public String resolve(DocumentNumberRule rule, Instant now) {
        ZonedDateTime value = now.atZone(rule.zoneId());
        return switch (rule.resetCycle()) {
            case NEVER -> "ALL";
            case YEAR -> value.format(DateTimeFormatter.ofPattern("yyyy"));
            case MONTH -> value.format(DateTimeFormatter.ofPattern("yyyyMM"));
            case DAY -> value.format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        };
    }
}
