package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.AccountBaselineSnapshot;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Current account configuration, fenced with the business transaction; missing data never grants access. */
public final class JdbcAccountBaselineStore {
    private final JdbcTemplate jdbc;
    private final OperationRegistry registry;

    public JdbcAccountBaselineStore(DataSource source, OperationRegistry registry) {
        this(new JdbcTemplate(Objects.requireNonNull(source)), registry);
    }

    JdbcAccountBaselineStore(JdbcTemplate jdbc, OperationRegistry registry) {
        this.jdbc = Objects.requireNonNull(jdbc);
        jdbc.setQueryTimeout(5);
        this.registry = Objects.requireNonNull(registry);
    }

    public AccountBaselineSnapshot read(String family, PolicyModel.ScopeKind scope) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Baseline requires its current business transaction");
        // Even callers which have not loaded their release yet follow the publisher's lock order.
        var policyHeads=jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE");
        if(policyHeads.size()!=1 || !(policyHeads.getFirst().get("epoch") instanceof Number epoch) || epoch.longValue()<0)
            throw new IllegalStateException("Policy publication ordering anchor required");
        var heads = jdbc.query("SELECT revision,digest,enabled FROM account_baseline_head WHERE BINARY family=BINARY ? AND BINARY scope_type=BINARY ? FOR SHARE",
                (row, index) -> new Head(row.getLong("revision"), row.getString("digest"), row.getBoolean("enabled")), family, scope.name());
        if (heads.size() != 1) throw denied("Explicit account baseline configuration required");
        var head = heads.getFirst();
        var encoded = new StringBuilder();
        var rules = jdbc.query("SELECT action,resource_type,condition_document,revision FROM account_baseline_rule WHERE BINARY family=BINARY ? AND BINARY scope_type=BINARY ? ORDER BY BINARY action LIMIT 257 FOR SHARE", (row, index) -> {
            String action = row.getString("action"), resource = row.getString("resource_type"), document = row.getString("condition_document");
            long revision = row.getLong("revision");
            if (revision != head.revision() || document == null || document.length() > 65536)
                throw denied("Baseline revision or condition is invalid");
            var operation = registry.requireAction(action);
            if (!operation.resourceType().equals(resource)) throw denied("Baseline operation resource mismatch");
            encoded.append(action).append('\t').append(resource).append('\t').append(revision).append('\t').append(document).append('\n');
            return new AccountBaselineSnapshot.Rule(action, resource, GrantSourceConditions.decode(document));
        }, family, scope.name());
        if (!digest(encoded.toString()).equals(head.digest())) throw denied("Baseline configuration digest mismatch");
        var snapshot = new AccountBaselineSnapshot(family, scope, head.revision(), head.digest(), head.enabled(), rules);
        // Published conditions must be typed against the current installed execution contracts.
        var policyScope = new PolicyModel.Scope(scope, scope == PolicyModel.ScopeKind.PLATFORM ? "platform" : "baseline-validation");
        if (snapshot.enabled()) snapshot.effectiveRelease(new PolicyRelease(1, List.of(), List.of()), policyScope,
                rules.stream().map(AccountBaselineSnapshot.Rule::action).collect(java.util.stream.Collectors.toSet())).compile(registry, Set.of());
        return snapshot;
    }

    static String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private record Head(long revision, String digest, boolean enabled) {}
    private static AccessDeniedException denied(String message) { return new AccessDeniedException(message); }
}
