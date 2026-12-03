package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.api.DuplicatePolicy;
import com.tiny.platform.numbering.api.EncodingMode;
import com.tiny.platform.numbering.api.GapPolicy;
import com.tiny.platform.numbering.core.NumberingRulePolicyProvider;
import com.tiny.platform.numbering.core.RuntimeNumberingPolicy;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class JdbcNumberingRulePolicyProvider implements NumberingRulePolicyProvider {
    private final JdbcClient jdbc;

    public JdbcNumberingRulePolicyProvider(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public RuntimeNumberingPolicy getRequired(String tenantId, String ruleCode) {
        return jdbc.sql("""
                        SELECT v.encoding_mode, v.duplicate_policy, v.gap_policy, v.identifier_flag
                        FROM document_number_rule r
                        JOIN document_number_rule_version v
                          ON v.tenant_id = r.tenant_id AND v.id = r.current_version_id
                        WHERE r.tenant_id = :tenantId AND r.rule_code = :ruleCode
                          AND r.status = 'ENABLED' AND v.status = 'PUBLISHED'
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode)
                .query((rs, rowNum) -> new RuntimeNumberingPolicy(
                        EncodingMode.valueOf(rs.getString("encoding_mode")),
                        DuplicatePolicy.valueOf(rs.getString("duplicate_policy")),
                        GapPolicy.valueOf(rs.getString("gap_policy")),
                        rs.getBoolean("identifier_flag")))
                .optional().orElseThrow(() -> new IllegalArgumentException("numbering policy not found"));
    }
}
