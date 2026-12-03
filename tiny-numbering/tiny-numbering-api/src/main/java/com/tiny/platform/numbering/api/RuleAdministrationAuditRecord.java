package com.tiny.platform.numbering.api;

import java.time.Instant;

public record RuleAdministrationAuditRecord(
        long auditId, String ruleCode, Integer version, String action, String reason,
        String beforeSnapshot, String afterSnapshot, String callEntry, String actorId,
        String correlationId, String nodeId, Instant createdAt) {
}
