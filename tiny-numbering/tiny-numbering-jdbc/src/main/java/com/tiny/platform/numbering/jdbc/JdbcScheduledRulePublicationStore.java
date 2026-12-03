package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.ScheduledPublication;
import com.tiny.platform.numbering.core.ScheduledRulePublicationStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;

public final class JdbcScheduledRulePublicationStore implements ScheduledRulePublicationStore {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcScheduledRulePublicationStore(JdbcClient jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public long schedule(String tenantId, String ruleCode, int version,
                         long expectedLockVersion, Instant publishAt, Instant now) {
        jdbc.sql("""
                        INSERT INTO numbering_rule_publication_schedule
                          (tenant_id, rule_code, version_no, expected_lock_version,
                           publish_at, status, attempts, created_at, updated_at)
                        VALUES (:tenantId, :ruleCode, :version, :lockVersion,
                                :publishAt, 'PENDING', 0, :now, :now)
                        ON DUPLICATE KEY UPDATE expected_lock_version = VALUES(expected_lock_version),
                          publish_at = VALUES(publish_at), status = 'PENDING', attempts = 0,
                          lease_until = NULL, lease_token = NULL, requested_by_user_id = NULL, last_error = NULL, updated_at = VALUES(updated_at)
                        """).param("tenantId", tenantId).param("ruleCode", ruleCode)
                .param("version", version).param("lockVersion", expectedLockVersion)
                .param("publishAt", publishAt).param("now", now).update();
        return jdbc.sql("""
                        SELECT id FROM numbering_rule_publication_schedule
                        WHERE tenant_id <=> :tenantId AND rule_code = :ruleCode AND version_no = :version
                        """).param("tenantId", tenantId).param("ruleCode", ruleCode)
                .param("version", version).query(Long.class).single();
    }

    @Override
    public Optional<ScheduledPublication> claimDue(Instant now, Instant leaseUntil) {
        String token=java.util.UUID.randomUUID().toString().replace("-", "");
        Optional<ScheduledPublication> result = transactions.execute(status -> {
            var task = jdbc.sql("""
                            SELECT id, tenant_id, rule_code, version_no, expected_lock_version
                            FROM numbering_rule_publication_schedule
                            WHERE publish_at <= :now
                              AND (status = 'PENDING' OR (status = 'RUNNING' AND lease_until <= :now))
                            ORDER BY publish_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                            """).param("now", now)
                    .query((rs, rowNum) -> new ScheduledPublication(
                            rs.getLong("id"), rs.getString("tenant_id"), rs.getString("rule_code"),
                            rs.getInt("version_no"), rs.getLong("expected_lock_version"),token)).optional();
            task.ifPresent(value -> jdbc.sql("""
                            UPDATE numbering_rule_publication_schedule
                            SET status = 'RUNNING', lease_until = :leaseUntil, lease_token=:token,
                                attempts = attempts + 1, updated_at = :now
                            WHERE id = :id
                            """).param("leaseUntil", leaseUntil).param("now", now)
                    .param("id", value.scheduleId()).param("token", token).update());
            return task;
        });
        return result == null ? Optional.empty() : result;
    }

    @Override
    public void complete(ScheduledPublication task, Instant now) {
        jdbc.sql("""
                        UPDATE numbering_rule_publication_schedule
                        SET status = 'COMPLETED', lease_until = NULL, completed_at = :now,
                            updated_at = :now WHERE id = :id AND status = 'RUNNING' AND lease_token=:token AND lease_until>:now
                        """).param("now", now).param("id", task.scheduleId()).param("token", task.leaseToken()).update();
    }

    @Override
    public void fail(ScheduledPublication task, String error, Instant now) {
        jdbc.sql("""
                        UPDATE numbering_rule_publication_schedule
                        SET status = 'FAILED', lease_until = NULL, last_error = :error,
                            updated_at = :now WHERE id = :id AND status = 'RUNNING' AND lease_token=:token AND lease_until>:now
                        """).param("error", error).param("now", now).param("id", task.scheduleId()).param("token", task.leaseToken()).update();
    }
}
