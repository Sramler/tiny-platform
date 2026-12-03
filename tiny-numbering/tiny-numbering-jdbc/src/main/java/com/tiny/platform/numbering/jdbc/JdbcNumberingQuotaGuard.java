package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.NumberingQuotaGuard;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;

/** Must be invoked inside the caller's REQUIRED transaction. */
public final class JdbcNumberingQuotaGuard implements NumberingQuotaGuard {
    private final JdbcClient jdbc;

    public JdbcNumberingQuotaGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void assertCanCreateRule(String tenantId, String ruleCode, Instant now) {
        if (existsRule(tenantId, ruleCode)) return;
        Limits limits = lockLimits(tenantId);
        // Another transaction may have created the same logical rule while this
        // transaction was waiting for the tenant subscription lock.
        if (existsRule(tenantId, ruleCode)) return;
        if (limits == null || limits.ruleLimit() < 0) return;
        long used = jdbc.sql("SELECT COUNT(*) FROM document_number_rule WHERE tenant_id <=> :tenantId")
                .param("tenantId", tenantId).query(Long.class).single();
        if (used >= limits.ruleLimit()) {
            throw new IllegalStateException("numbering rule quota exceeded: " + used + "/" + limits.ruleLimit());
        }
    }

    @Override
    public void consumeAllocation(String tenantId, Instant now) {
        Limits limits = lockLimits(tenantId);
        if (limits == null || limits.allocationLimit() < 0) return;
        String month = YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();
        jdbc.sql("""
                INSERT INTO numbering_monthly_usage
                  (tenant_id, usage_month, allocation_count, created_at, updated_at)
                VALUES (:tenantId, :month, 0, :now, :now)
                ON DUPLICATE KEY UPDATE updated_at = updated_at
                """).param("tenantId", tenantId).param("month", month).param("now", now).update();
        long used = jdbc.sql("""
                SELECT allocation_count FROM numbering_monthly_usage
                WHERE tenant_id <=> :tenantId AND usage_month = :month FOR UPDATE
                """).param("tenantId", tenantId).param("month", month).query(Long.class).single();
        if (used >= limits.allocationLimit()) {
            throw new IllegalStateException("monthly numbering allocation quota exceeded: "
                    + used + "/" + limits.allocationLimit());
        }
        jdbc.sql("""
                UPDATE numbering_monthly_usage SET allocation_count = allocation_count + 1,
                    updated_at = :now WHERE tenant_id <=> :tenantId AND usage_month = :month
                """).param("tenantId", tenantId).param("month", month).param("now", now).update();
    }

    private boolean existsRule(String tenantId, String ruleCode) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM document_number_rule
                WHERE tenant_id <=> :tenantId AND rule_code = :ruleCode
                """).param("tenantId", tenantId).param("ruleCode", ruleCode)
                .query(Long.class).single() > 0;
    }

    private Limits lockLimits(String tenantId) {
        return jdbc.sql("""
                SELECT COALESCE(subscription.rule_limit_override, plan.rule_limit) rule_limit,
                       COALESCE(subscription.monthly_allocation_limit_override,
                                plan.monthly_allocation_limit) allocation_limit
                FROM numbering_tenant_subscription subscription
                JOIN numbering_plan_quota plan ON plan.plan_code = subscription.plan_code
                WHERE subscription.tenant_id <=> :tenantId AND subscription.enabled = 1
                  AND plan.enabled = 1 FOR UPDATE
                """).param("tenantId", tenantId).query((rs, row) -> new Limits(
                        rs.getInt("rule_limit"), rs.getLong("allocation_limit")))
                .optional().orElse(null);
    }

    private record Limits(int ruleLimit, long allocationLimit) { }
}
