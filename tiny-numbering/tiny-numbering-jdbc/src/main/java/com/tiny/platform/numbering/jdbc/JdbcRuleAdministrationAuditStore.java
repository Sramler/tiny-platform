package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.NumberingInvocationContext;
import com.tiny.platform.numbering.core.RuleAdministrationAuditStore;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.List;
import com.tiny.platform.numbering.api.RuleAdministrationAuditRecord;

public final class JdbcRuleAdministrationAuditStore implements RuleAdministrationAuditStore {
    private final JdbcClient jdbc;

    public JdbcRuleAdministrationAuditStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(String tenantId, String ruleCode, Integer version, String action,
                       String reason, String beforeSnapshot, String afterSnapshot, Instant now) {
        var invocation = NumberingInvocationContext.current();
        jdbc.sql("""
                        INSERT INTO numbering_rule_administration_audit
                          (tenant_id, rule_code, version_no, action, reason,
                           before_snapshot, after_snapshot, call_entry, actor_id,
                           correlation_id, node_id, created_at)
                        VALUES (:tenantId, :ruleCode, :version, :action, :reason,
                                :beforeSnapshot, :afterSnapshot, :callEntry, :actorId,
                                :correlationId, :nodeId, :now)
                        """).param("tenantId", tenantId).param("ruleCode", ruleCode)
                .param("version", version).param("action", action).param("reason", reason)
                .param("beforeSnapshot", beforeSnapshot).param("afterSnapshot", afterSnapshot)
                .param("callEntry", invocation.entryPoint()).param("actorId", invocation.actorId())
                .param("correlationId", invocation.correlationId()).param("nodeId", nodeId())
                .param("now", now).update();
    }

    @Override
    public List<RuleAdministrationAuditRecord> list(
            String tenantId, String ruleCode, String action, int limit, long afterId) {
        return jdbc.sql("""
                        SELECT id, rule_code, version_no, action, reason, before_snapshot,
                               after_snapshot, call_entry, actor_id, correlation_id, node_id, created_at
                        FROM numbering_rule_administration_audit
                        WHERE tenant_id <=> :tenantId AND id > :afterId
                          AND (:ruleCode IS NULL OR rule_code = :ruleCode)
                          AND (:action IS NULL OR action = :action)
                        ORDER BY id LIMIT :limit
                        """).param("tenantId", tenantId).param("afterId", afterId)
                .param("ruleCode", blank(ruleCode)).param("action", blank(action)).param("limit", limit)
                .query((rs, rowNum) -> new RuleAdministrationAuditRecord(
                        rs.getLong("id"), rs.getString("rule_code"),
                        rs.getObject("version_no", Integer.class), rs.getString("action"),
                        rs.getString("reason"), rs.getString("before_snapshot"),
                        rs.getString("after_snapshot"), rs.getString("call_entry"),
                        rs.getString("actor_id"), rs.getString("correlation_id"),
                        rs.getString("node_id"), rs.getTimestamp("created_at").toInstant())).list();
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String nodeId() {
        String value = System.getenv("HOSTNAME");
        if (value == null || value.isBlank()) value = System.getProperty("tiny.numbering.node-id", "local");
        return value.substring(0, Math.min(value.length(), 128));
    }
}
