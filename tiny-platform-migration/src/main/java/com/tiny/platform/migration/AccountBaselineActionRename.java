package com.tiny.platform.migration;

import org.springframework.jdbc.core.JdbcTemplate;

final class AccountBaselineActionRename {
    private AccountBaselineActionRename() {}

    static void apply(JdbcTemplate jdbc, String oldAction, String newAction) {
        for (var head : jdbc.queryForList("""
                SELECT h.family,h.scope_type,h.revision,h.digest FROM account_baseline_head h
                WHERE EXISTS (SELECT 1 FROM account_baseline_rule r WHERE r.family=h.family
                    AND r.scope_type=h.scope_type AND r.action=?)
                ORDER BY h.family,h.scope_type FOR UPDATE
                """, oldAction)) {
            String family = (String) head.get("family"), scope = (String) head.get("scope_type");
            long revision = ((Number) head.get("revision")).longValue();
            if (!digest(jdbc, family, scope, revision).equals(head.get("digest")))
                throw new IllegalStateException("Account baseline digest mismatch");
            long next = Math.addExact(revision, 1);
            jdbc.update("""
                UPDATE account_baseline_rule SET revision=?,
                    action=CASE WHEN action=? THEN ? ELSE action END
                WHERE family=? AND scope_type=? AND revision=?
                """, next, oldAction, newAction, family, scope, revision);
            if (jdbc.update("UPDATE account_baseline_head SET revision=?,digest=? WHERE family=? AND scope_type=? AND revision=?",
                    next, digest(jdbc, family, scope, next), family, scope, revision) != 1)
                throw new IllegalStateException("Account baseline revision changed");
        }
    }

    private static String digest(org.springframework.jdbc.core.JdbcTemplate jdbc, String family, String scope, long revision) {
        var canonical = new StringBuilder();
        jdbc.query("SELECT action,resource_type,revision,condition_document FROM account_baseline_rule WHERE family=? AND scope_type=? ORDER BY BINARY action FOR UPDATE",
            (org.springframework.jdbc.core.RowCallbackHandler) row -> {
                if (row.getLong(3) != revision) throw new IllegalStateException("Baseline rule revision mismatch");
                canonical.append(row.getString(1)).append('\t').append(row.getString(2)).append('\t')
                    .append(revision).append('\t').append(row.getString(4)).append('\n');
            }, family, scope);
        return com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration.sha(canonical.toString());
    }

}
