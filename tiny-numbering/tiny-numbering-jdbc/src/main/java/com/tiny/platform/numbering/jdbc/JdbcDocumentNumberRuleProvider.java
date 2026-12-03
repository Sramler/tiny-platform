package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.DocumentNumberRule;
import com.tiny.platform.numbering.core.DocumentNumberRuleProvider;
import com.tiny.platform.numbering.core.ResetCycle;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public final class JdbcDocumentNumberRuleProvider implements DocumentNumberRuleProvider {

    private final JdbcClient jdbc;

    public JdbcDocumentNumberRuleProvider(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public DocumentNumberRule getRequired(String tenantId, String ruleCode) {
        return jdbc.sql("""
                        SELECT r.tenant_id, r.rule_code, v.version_no, v.pattern,
                               v.reset_cycle, v.timezone, v.initial_value, v.step_value,
                               v.max_value, v.allowed_variables, r.status
                        FROM document_number_rule r
                        JOIN document_number_rule_version v ON v.id = r.current_version_id
                          AND v.tenant_id = r.tenant_id
                        WHERE r.tenant_id = :tenantId AND r.rule_code = :ruleCode
                          AND v.status = 'PUBLISHED'
                        """)
                .param("tenantId", tenantId)
                .param("ruleCode", ruleCode)
                .query((rs, rowNum) -> new DocumentNumberRule(
                        rs.getString("tenant_id"),
                        rs.getString("rule_code"),
                        rs.getInt("version_no"),
                        rs.getString("pattern"),
                        ResetCycle.valueOf(rs.getString("reset_cycle")),
                        ZoneId.of(rs.getString("timezone")),
                        rs.getLong("initial_value"),
                        rs.getInt("step_value"),
                        rs.getObject("max_value", Long.class),
                        variables(rs.getString("allowed_variables")),
                        "ENABLED".equals(rs.getString("status"))))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("document number rule not found"));
    }

    private static Set<String> variables(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
