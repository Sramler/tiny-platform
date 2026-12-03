package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Current platform identity and role sources held through the owning transaction.
 * Callers still bind trusted scope/object facts, lock the policy head and execute the final PDP.
 * A source callback is not an authorization decision.
 */
public final class JdbcPlatformRoleGrantFence {
    public record Sources(List<PlatformRoleGrantReader.GrantView> grants, Instant observedAt, Instant validUntil) {
        public Sources { grants = List.copyOf(grants); Objects.requireNonNull(observedAt); Objects.requireNonNull(validUntil); }
    }
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcCurrentPlatformRoleGrantReader reader;
    private final Clock clock;
    private final ZoneId storedTimeZone;

    public JdbcPlatformRoleGrantFence(DataSource source, ZoneId storedTimeZone, Clock clock) {
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        reader = new JdbcCurrentPlatformRoleGrantReader(source, storedTimeZone);
        this.clock = Objects.requireNonNull(clock);
        this.storedTimeZone=Objects.requireNonNull(storedTimeZone);
    }

    public <T> T execute(long actor, String action, Function<Sources, T> operation) {
        if(action==null)throw new IllegalArgumentException("Canonical platform action required");
        return executeActions(actor,Set.of(action),operation);
    }
    public <T> T execute(long actor, String action, Function<Sources, T> operation,
                         Function<SourceRejected, ? extends RuntimeException> commitRejection) {
        return executeComposite(actor, Set.of(action), Set.of(), operation, Objects.requireNonNull(commitRejection));
    }
    /** One source fence for a bounded composite operation; each final PDP still checks its own action. */
    public <T> T executeActions(long actor, Set<String> requestedActions, Function<Sources, T> operation) {
        Objects.requireNonNull(operation);
        return executeComposite(actor, requestedActions, Set.of(), operation);
    }
    /** All required sources plus at least one alternative; each action still needs its final object PDP. */
    public <T> T executeRequiredAndAnyOf(long actor, Set<String> requiredActions, Set<String> alternatives, Function<Sources,T> operation) {
        if (alternatives == null || alternatives.isEmpty() || !java.util.Collections.disjoint(requiredActions, alternatives)) {
            throw new IllegalArgumentException("Distinct nonempty alternative actions required");
        }
        return executeComposite(actor, requiredActions, alternatives, operation);
    }
    private <T> T executeComposite(long actor, Set<String> requiredActions, Set<String> alternatives, Function<Sources,T> operation) {
        return executeComposite(actor, requiredActions, alternatives, operation, rejection -> rejection);
    }
    private <T> T executeComposite(long actor, Set<String> requiredActions, Set<String> alternatives,
                                  Function<Sources,T> operation,
                                  Function<SourceRejected, ? extends RuntimeException> commitRejection) {
        Objects.requireNonNull(operation);
        Set<String> required=Set.copyOf(Objects.requireNonNull(requiredActions));
        Set<String> optional=Set.copyOf(Objects.requireNonNull(alternatives));
        var requested=new java.util.HashSet<>(required);requested.addAll(optional);
        Set<String> actions=Set.copyOf(requested);
        if (actor <= 0 || actions.isEmpty() || actions.size()>32 || actions.stream().anyMatch(action->!action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}"))) {
            throw new IllegalArgumentException("Canonical platform subject and action required");
        }
        requireTransaction();
        // Discover only this actor's potential ancestry, then take current locks in
        // graph -> source -> actor order. Discovery never constitutes authority.
        var lockedRoles = lockSources(actor);
        var users = jdbc.queryForList("SELECT CAST(enabled AS SIGNED) enabled,CAST(account_non_expired AS SIGNED) account_non_expired,"
            + "CAST(account_non_locked AS SIGNED) account_non_locked,CAST(credentials_non_expired AS SIGNED) credentials_non_expired "
            + "FROM `user` WHERE id=? FOR SHARE", actor);
        JdbcVerifiedCredentialFence.lock(jdbc,actor,null,"PLATFORM",null,clock,storedTimeZone);
        var profiles = jdbc.queryForList("SELECT status FROM platform_user_profile WHERE user_id=? FOR SHARE", String.class, actor);
        if (users.size() != 1 || !users.getFirst().values().stream().allMatch(value -> value instanceof Number number && number.longValue() == 1)
                || !profiles.equals(List.of("ACTIVE"))) {
            throw new SourceRejected("Current platform identity is not active");
        }
        verifyCurrentRoots(actor, lockedRoles);
        Instant observed = clock.instant();
        var grants = reader.readActions(actor, actions, observed);
        var present=grants.stream().map(PlatformRoleGrantReader.GrantView::action).collect(java.util.stream.Collectors.toSet());
        if (required.isEmpty() || !present.containsAll(required) || (!optional.isEmpty() && java.util.Collections.disjoint(present, optional))) throw new SourceRejected("No current platform authority source");
        var current = capture(grants, observed);
        requireFresh(current);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                try { requireFresh(current); }
                catch (SourceRejected rejected) { throw commitRejection.apply(rejected); }
            }
        });
        T result = operation.apply(current);
        requireFresh(current);
        return result;
    }

    /**
     * Holds only the named subjects' current source rows for protocols that verify
     * independent persisted credentials, such as two-party policy publication.
     * This deliberately does not accept credentials, return grants or authorize an
     * action: callers must still verify every original proof and execute its PDP.
     */
    public void lockSourceRows(java.util.Collection<Long> subjects) {
        if (subjects == null || subjects.isEmpty() || subjects.size() > 32
                || subjects.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Bounded explicit platform subjects required");
        }
        requireTransaction();
        var planned = new java.util.TreeMap<Long, Set<Long>>();
        for (long actor : new java.util.TreeSet<>(subjects)) planned.put(actor, lockSources(actor));
        planned.forEach(this::verifyCurrentRoots);
    }

    private void verifyCurrentRoots(long actor, Set<Long> lockedRoles) {
        var currentRoots = jdbc.queryForList(ASSIGNMENTS + " FOR SHARE", Long.class, actor);
        bounded(currentRoots);
        if (!lockedRoles.containsAll(currentRoots)) {
            throw new SourceRejected("Platform role assignments changed during source locking; retry required");
        }
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(
                    TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new IllegalStateException("Platform source fence requires owned writable repeatable-read transaction");
        }
        var connection = DataSourceUtils.getConnection(source);
        try {
            if (!DataSourceUtils.isConnectionTransactional(connection, source)) {
                throw new IllegalStateException("Platform source and business must share a transaction datasource");
            }
        } finally { DataSourceUtils.releaseConnection(connection, source); }
    }

    public static final class SourceRejected extends IllegalStateException {
        public SourceRejected(String message) { super(message); }
    }
    static Sources capture(List<PlatformRoleGrantReader.GrantView> grants, Instant observed) {
        // Source rows remain locked in this transaction. Keep the earliest real
        // assignment expiry; transaction duration is enforced separately by the owner.
        Instant deadline=grants.stream().map(PlatformRoleGrantReader.GrantView::endsAt)
            .min(Instant::compareTo).orElseThrow(()->new SourceRejected("No current platform authority source"));
        return new Sources(grants,observed,deadline);
    }
    void requireFresh(Sources current) {
        Instant now = clock.instant();
        if (now.isBefore(current.observedAt()) || !now.isBefore(current.validUntil())) {
            throw new SourceRejected("Platform authority expired before commit");
        }
    }
    private static final String ASSIGNMENTS = "SELECT role_id FROM role_assignment WHERE principal_id=? "
        + "AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'PLATFORM' "
        + "AND scope_id IS NULL AND tenant_id IS NULL ORDER BY id LIMIT 10001";

    Set<Long> lockSources(long actor) {
        var planned = new java.util.TreeSet<Long>();
        var roots = jdbc.queryForList(ASSIGNMENTS, Long.class, actor);
        bounded(roots);
        var pending = new java.util.ArrayDeque<Long>(roots);
        int edges = 0;
        while (!pending.isEmpty()) {
            long role = pending.removeFirst();
            if (!planned.add(role)) continue;
            bounded(planned);
            var parents = jdbc.queryForList("SELECT parent_role_id FROM role_hierarchy FORCE INDEX (idx_role_hierarchy_tenant_child) WHERE child_role_id=? "
                + "AND tenant_id IS NULL ORDER BY parent_role_id LIMIT 10001", Long.class, role);
            bounded(parents);
            edges += parents.size();
            if (edges > 10000) throw new IllegalStateException("Platform source lock budget exceeded");
            pending.addAll(parents);
        }
        // Include a non-indexed column: a covering index lock alone permits a
        // writer to acquire PRIMARY first and deadlock on later source ranges.
        for (long role : planned) jdbc.queryForList(
            "SELECT id,description FROM role WHERE id=? AND tenant_id IS NULL FOR SHARE", role);
        for (long role : planned) {
            var currentParents = jdbc.queryForList("SELECT parent_role_id FROM role_hierarchy FORCE INDEX (idx_role_hierarchy_tenant_child) WHERE child_role_id=? "
                + "AND tenant_id IS NULL ORDER BY parent_role_id LIMIT 10001 FOR SHARE", Long.class, role);
            bounded(currentParents);
            if (!planned.containsAll(currentParents)) {
                throw new SourceRejected("Platform role hierarchy changed during source locking; retry required");
            }
        }
        var permissions = new java.util.TreeSet<Long>();
        int bindings = 0;
        for (long role : planned) {
            var ids = jdbc.queryForList("SELECT permission_id FROM role_permission FORCE INDEX (uk_role_permission_tenant) WHERE role_id=? "
                + "AND normalized_tenant_id=0 ORDER BY permission_id LIMIT 10001 FOR SHARE", Long.class, role);
            bindings += ids.size();
            if (bindings > 10000) throw new IllegalStateException("Platform source lock budget exceeded");
            permissions.addAll(ids);
            // Lock condition/activation rows and missing-key ranges too. Holding
            // the role's binding range prevents concurrent insertion/removal.
            bounded(jdbc.queryForList("SELECT rp.id FROM role_permission rp FORCE INDEX (uk_role_permission_tenant) "
                + "LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id "
                + "LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id "
                + "WHERE rp.role_id=? AND rp.normalized_tenant_id=0 ORDER BY rp.id LIMIT 10001 FOR SHARE",
                Long.class, role));
        }
        if (!permissions.isEmpty()) {
            // Drive primary-key probes from the same distinct, ascending IDs as the graph fence.
            // Scanning a permission index by scope would lock unrelated roles' permissions.
            String orderedIds = permissions.stream().map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
            jdbc.queryForList("""
                SELECT /*+ NO_BNL(p) NO_BKA(p) */ p.id
                FROM JSON_TABLE(?, '$[*]' COLUMNS (id BIGINT PATH '$')) ids
                STRAIGHT_JOIN permission p FORCE INDEX (PRIMARY) ON p.id=ids.id
                WHERE p.normalized_tenant_id=0 FOR SHARE OF p
                """, Long.class, orderedIds);
        }
        return Set.copyOf(planned);
    }
    private static void bounded(java.util.Collection<?> rows) {
        if (rows.size() > 10000) throw new IllegalStateException("Platform source lock budget exceeded");
    }
}
