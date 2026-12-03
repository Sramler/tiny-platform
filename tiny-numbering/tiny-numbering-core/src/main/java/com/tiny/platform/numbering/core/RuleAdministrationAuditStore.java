package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.util.List;
import com.tiny.platform.numbering.api.RuleAdministrationAuditRecord;

public interface RuleAdministrationAuditStore {
    void record(String tenantId, String ruleCode, Integer version, String action,
                String reason, String beforeSnapshot, String afterSnapshot, Instant now);

    default List<RuleAdministrationAuditRecord> list(
            String tenantId, String ruleCode, String action, int limit, long afterId) {
        throw new UnsupportedOperationException("rule audit query is not configured");
    }

    static RuleAdministrationAuditStore noop() {
        return (tenantId, ruleCode, version, action, reason, before, after, now) -> {};
    }
}
