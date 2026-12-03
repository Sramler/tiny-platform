package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.NumberingOutboxEvent;
import com.tiny.platform.numbering.core.NumberingOutboxStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

public final class JdbcNumberingOutboxStore implements NumberingOutboxStore {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcNumberingOutboxStore(JdbcClient jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public List<NumberingOutboxEvent> claim(String owner, Instant now, Instant leaseUntil, int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("limit must be 1..1000");
        return transactions.execute(status -> {
            List<String> ids = jdbc.sql("""
                    SELECT id FROM numbering_outbox_event
                    WHERE status IN ('PENDING','RETRY') AND available_at <= :now
                      AND (lease_until IS NULL OR lease_until < :now)
                    ORDER BY occurred_at,id LIMIT :limit FOR UPDATE SKIP LOCKED
                    """).param("now", now).param("limit", limit).query(String.class).list();
            if (ids.isEmpty()) return List.of();
            for (String id : ids) jdbc.sql("""
                    UPDATE numbering_outbox_event SET status='PROCESSING', lease_owner=:owner,
                      lease_until=:leaseUntil, attempts=attempts+1 WHERE id=:id
                    """).param("owner", owner).param("leaseUntil", leaseUntil).param("id", id).update();
            return jdbc.sql("SELECT * FROM numbering_outbox_event WHERE lease_owner=:owner AND id IN (:ids) ORDER BY occurred_at,id")
                    .param("owner", owner).param("ids", ids).query((rs, row) -> new NumberingOutboxEvent(
                            rs.getString("id"), rs.getString("tenant_id"), rs.getString("event_type"),
                            rs.getString("aggregate_type"), rs.getString("aggregate_id"), rs.getString("payload_json"),
                            rs.getString("request_id"), rs.getInt("attempts"), rs.getTimestamp("occurred_at").toInstant())).list();
        });
    }

    @Override
    public void markPublished(String id, String owner, Instant now) {
        int changed = jdbc.sql("""
                UPDATE numbering_outbox_event SET status='PUBLISHED', published_at=:now,
                  lease_owner=NULL, lease_until=NULL, last_error=NULL
                WHERE id=:id AND status='PROCESSING' AND lease_owner=:owner
                """).param("now", now).param("id", id).param("owner", owner).update();
        if (changed != 1) throw new IllegalStateException("outbox lease lost: " + id);
    }

    @Override
    public void markFailed(String id, String owner, Instant retryAt, String error, int maxAttempts) {
        int changed = jdbc.sql("""
                UPDATE numbering_outbox_event
                SET status=CASE WHEN attempts >= :maxAttempts THEN 'DEAD' ELSE 'RETRY' END,
                    available_at=:retryAt, lease_owner=NULL, lease_until=NULL, last_error=:error
                WHERE id=:id AND status='PROCESSING' AND lease_owner=:owner
                """).param("maxAttempts", maxAttempts).param("retryAt", retryAt)
                .param("error", error).param("id", id).param("owner", owner).update();
        if (changed != 1) throw new IllegalStateException("outbox lease lost: " + id);
    }
}
