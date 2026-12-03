package com.tiny.platform.infrastructure.auth.audit.pbac;

import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** Holds mutable owner facts for exactly the audit rows contributing to this query snapshot. */
final class AuditTenantRows {
    private static final int BATCH_SIZE = 256;

    private AuditTenantRows() {}

    static void lockContributors(JdbcTemplate jdbc, NamedParameterJdbcTemplate named,
            String relation, String predicate, Map<String,Object> parameters, Runnable requireFresh) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Audit owner reads require the query transaction");
        long after = 0;
        // The caller owns a repeatable-read transaction: discovery, count, summary and output
        // use one snapshot. Newly appended events belong to the next query. No audit row/gap
        // locks are taken, so the independent decision audit can still insert its event.
        while (true) {
            requireFresh.run();
            var values = new HashMap<String,Object>(parameters);
            values.put("auditOwnerAfter", after);
            values.put("auditOwnerBatch", BATCH_SIZE);
            var owners = named.queryForList("SELECT DISTINCT a.tenant_id,a.owner_lifecycle FROM " + relation
                + " WHERE (" + predicate + ") AND a.tenant_id>:auditOwnerAfter"
                + " ORDER BY a.tenant_id LIMIT :auditOwnerBatch", values);
            if (owners.isEmpty()) return;
            for (var owner : owners) {
                long id = ((Number) owner.get("tenant_id")).longValue();
                if (id <= after) throw new IllegalStateException("Audit owner discovery is not ordered");
                var current = jdbc.queryForList("SELECT lifecycle_status FROM tenant WHERE id=? FOR SHARE", String.class, id);
                if (current.size() != 1 || !java.util.Objects.equals(owner.get("owner_lifecycle"), current.getFirst()))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Audit owner changed during query; retry required");
                after = id;
            }
            requireFresh.run();
            if (owners.size() < BATCH_SIZE) return;
        }
    }
}
