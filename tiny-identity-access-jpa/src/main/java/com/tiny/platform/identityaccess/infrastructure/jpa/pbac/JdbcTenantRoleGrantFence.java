package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Commit fence for direct tenant capability sources. The callback must still run the registered
 * operation's PDP and protect policy/object facts; possessing a capability never allows an object.
 * Reads run after current locking reads, independent of the caller's repeatable-read snapshot.
 */
public final class JdbcTenantRoleGrantFence {
    public record Sources(List<TenantRoleGrantReader.GrantView> grants, Instant observedAt, Instant validUntil) {
        public Sources { grants = List.copyOf(grants); Objects.requireNonNull(observedAt); Objects.requireNonNull(validUntil); }
    }
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final JdbcCurrentTenantRoleGrantReader reader;
    private final Clock clock;
    private final ZoneId storedTimeZone;

    public JdbcTenantRoleGrantFence(DataSource source, ZoneId storedTimeZone, Clock clock) {
        dataSource = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        reader = new JdbcCurrentTenantRoleGrantReader(source, storedTimeZone);
        this.clock = Objects.requireNonNull(clock);
        this.storedTimeZone=Objects.requireNonNull(storedTimeZone);
    }

    /** Final PEP only: caller must own transaction completion and must not catch a denial to commit. */
    public <T> T execute(long subjectId, long tenantId, String action, Function<Sources, T> operation) {
        if(action==null)throw new IllegalArgumentException("Canonical tenant action required");
        return executeActions(subjectId,tenantId,Set.of(action),operation);
    }
    /** Preserve every per-action grant association while locking the shared scope only once. */
    public <T> T executeActions(long subjectId, long tenantId, Set<String> requestedActions, Function<Sources, T> operation) {
        Objects.requireNonNull(operation);
        Set<String> actions=Set.copyOf(Objects.requireNonNull(requestedActions));
        if (subjectId <= 0 || tenantId <= 0 || actions.isEmpty() || actions.size()>32
                || actions.stream().anyMatch(action->!action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}"))) {
            throw new IllegalArgumentException("Canonical tenant, subject and action required");
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(
                    TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new IllegalStateException("Tenant source fence requires owned writable repeatable-read transaction");
        }
        var connection = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(dataSource);
        try {
            if (!org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection, dataSource)) {
                throw new IllegalStateException("Tenant sources and business must share a transaction datasource");
            }
        } finally {
            org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection, dataSource);
        }
        // Discover actor ancestry before taking identity locks, then lock graph -> sources -> actor.
        // Discovery never grants authority; current roots and parents must remain inside this closure.
        var lockedRoles=lockSources(subjectId,tenantId);
        lock("SELECT id FROM tenant WHERE id=? FOR SHARE", tenantId);
        lock("SELECT id FROM `user` WHERE id=? FOR SHARE", subjectId);
        JdbcVerifiedCredentialFence.lock(jdbc,subjectId,tenantId,"TENANT",tenantId,clock,storedTimeZone);
        lock("SELECT id FROM tenant_user FORCE INDEX (uk_tenant_user_tenant_user) WHERE tenant_id=? AND user_id=? FOR SHARE", tenantId, subjectId);
        var currentRoots=jdbc.queryForList(ASSIGNMENTS+" FOR SHARE",Long.class,tenantId,subjectId,tenantId);
        bounded(currentRoots);
        requireCurrentRoots(lockedRoles,currentRoots);
        Instant now = clock.instant();
        List<TenantRoleGrantReader.GrantView> grants = reader.readActions(subjectId, tenantId, actions, now);
        if (grants.isEmpty() || !grants.stream().map(TenantRoleGrantReader.GrantView::action).collect(java.util.stream.Collectors.toSet()).containsAll(actions)) { throw new SourceRejected("No current tenant capability source"); }
        var sources = capture(grants, now);
        requireFresh(sources);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { requireFresh(sources); }
        });
        T result = operation.apply(sources);
        requireFresh(sources);
        return result;
    }

    /** An absent/revoked authority is an authorization denial, distinct from database or transaction failures. */
    public static final class SourceRejected extends IllegalStateException {
        public SourceRejected(String message) { super(message); }
    }

    static Sources capture(List<TenantRoleGrantReader.GrantView> grants, Instant observed) {
        // The owning transaction holds the source anchors/ranges until commit. Source
        // expiry is a business deadline, not a one-second execution budget. Credential
        // lifetime and recent TOTP are independently fenced by their original proofs.
        Instant deadline=grants.stream().map(TenantRoleGrantReader.GrantView::endsAt)
            .min(Instant::compareTo).orElseThrow(()->new SourceRejected("No current tenant capability source"));
        return new Sources(grants,observed,deadline);
    }
    void requireFresh(Sources sources) {
        Instant now = clock.instant();
        if (now.isBefore(sources.observedAt()) || !now.isBefore(sources.validUntil())) {
            throw new SourceRejected("Tenant capability sources expired before commit");
        }
    }
    private void lock(String sql, Object... arguments) {
        jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) row -> {}, arguments);
    }
    private static final String ASSIGNMENTS="SELECT role_id FROM role_assignment FORCE INDEX (idx_role_assignment_scope_subject) WHERE tenant_id=? "
        + "AND principal_type='USER' AND principal_id=? AND scope_type='TENANT' AND scope_id=? ORDER BY role_id,id LIMIT 10001";
    static void requireCurrentRoots(Set<Long> planned,List<Long> current){
        if(!planned.containsAll(current))throw new SourceRejected("Tenant role assignments changed during source locking; retry required");
    }
    Set<Long> lockSources(long subjectId,long tenantId){
        var planned=new java.util.TreeSet<Long>();
        var roots=jdbc.queryForList(ASSIGNMENTS,Long.class,tenantId,subjectId,tenantId);bounded(roots);
        var pending=new java.util.ArrayDeque<Long>(roots);int edges=0;
        while(!pending.isEmpty()){
            long role=pending.removeFirst();if(!planned.add(role))continue;bounded(planned);
            var parents=jdbc.queryForList("SELECT parent_role_id FROM role_hierarchy FORCE INDEX (idx_role_hierarchy_tenant_child) WHERE tenant_id=? AND child_role_id=? ORDER BY parent_role_id LIMIT 10001",Long.class,tenantId,role);
            bounded(parents);edges+=parents.size();if(edges>10000)throw new IllegalStateException("Tenant source closure budget exceeded");pending.addAll(parents);
        }
        for(long role:planned)jdbc.queryForList("SELECT id,description FROM role WHERE id=? AND tenant_id=? FOR SHARE",role,tenantId);
        for(long role:planned){
            var parents=jdbc.queryForList("SELECT parent_role_id FROM role_hierarchy FORCE INDEX (idx_role_hierarchy_tenant_child) WHERE tenant_id=? AND child_role_id=? ORDER BY parent_role_id LIMIT 10001 FOR SHARE",Long.class,tenantId,role);bounded(parents);
            if(!planned.containsAll(parents))throw new SourceRejected("Tenant hierarchy changed during source locking; retry required");
        }
        var permissions=new java.util.TreeSet<Long>();int bindings=0;
        for(long role:planned){
            var ids=jdbc.queryForList("SELECT permission_id FROM role_permission FORCE INDEX (uk_role_permission_tenant) WHERE role_id=? AND normalized_tenant_id=? ORDER BY permission_id LIMIT 10001 FOR SHARE",Long.class,role,tenantId);
            bindings+=ids.size();if(bindings>10000)throw new IllegalStateException("Tenant source closure budget exceeded");permissions.addAll(ids);
            // Selecting joined columns prevents the optimizer from pruning the condition/proof locking reads.
            bounded(jdbc.queryForList("SELECT rp.id,c.revision,a.receipt_id FROM role_permission rp FORCE INDEX (uk_role_permission_tenant) LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id WHERE rp.role_id=? AND rp.normalized_tenant_id=? ORDER BY rp.id LIMIT 10001 FOR SHARE",role,tenantId));
        }
        for(long permission:permissions)jdbc.queryForList("SELECT id FROM permission WHERE id=? AND normalized_tenant_id=? FOR SHARE",Long.class,permission,tenantId);
        return Set.copyOf(planned);
    }
    private static void bounded(java.util.Collection<?> rows){if(rows.size()>10000)throw new IllegalStateException("Tenant source closure budget exceeded");}
}
