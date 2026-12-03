package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowHistoryPage;
import org.springframework.jdbc.core.RowMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import com.tiny.platform.workflow.api.WorkflowHistoryQuery;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fenced policy-filtered history query. No raw Camunda list or client-side authorization fallback. */
public final class WorkflowHistoryQueryExecutor {
    private record Projection<T>(String action, String point, String resource, WorkflowQueryRows.Source table, String columns, RowMapper<T> mapper) {}
    private static WorkflowQueryRows.Source table(String table, String actor) {
        // Both arguments are code-owned literals; no user-selected SQL identifiers.
        return new WorkflowQueryRows.Source(
            "t.*,t.TENANT_ID_ AS tenant_id,t.PROC_DEF_ID_ AS definition_id,t." + actor + " AS actor_id,"
                + "(t.END_TIME_ IS NOT NULL) AS ended", table, "t", "", "t.TENANT_ID_ <=> :queryTenant");
    }
    private static final WorkflowQueryRows.Source INSTANCE_TABLE = table("ACT_HI_PROCINST", "START_USER_ID_");
    private static final WorkflowQueryRows.Source TASK_TABLE = table("ACT_HI_TASKINST", "ASSIGNEE_");
    private static String time(ResultSet rs, int column) throws SQLException {
        var value = rs.getTimestamp(column); return value == null ? null : value.toInstant().toString();
    }
    private static String instanceState(String value) {
        if (value == null) return "unknown";
        return switch (value) {
            case "ACTIVE" -> "active";
            case "SUSPENDED" -> "suspended";
            case "COMPLETED" -> "completed";
            case "EXTERNALLY_TERMINATED", "INTERNALLY_TERMINATED" -> "terminated";
            default -> "unknown";
        };
    }
    private Projection<WorkflowHistoryPage.Instance> instances(){return new Projection<>(
        ((registry).requireExecutionPoints(Set.of("workflow-history-instance.list")).action()), ("workflow-history-instance.list"), ("workflow-history-instance"),
        INSTANCE_TABLE, "w.PROC_INST_ID_,w.PROC_DEF_ID_,w.PROC_DEF_KEY_,w.START_TIME_,w.END_TIME_,w.TENANT_ID_,w.STATE_",
        (rs, row) -> new WorkflowHistoryPage.Instance(rs.getString(1),rs.getString(2),rs.getString(3),time(rs,4),time(rs,5),rs.getString(6),instanceState(rs.getString(7))));}
    private Projection<WorkflowHistoryPage.Task> tasks(){return new Projection<>(
        ((registry).requireExecutionPoints(Set.of("workflow-history-task.list")).action()), ("workflow-history-task.list"), ("workflow-history-task"),
        TASK_TABLE, "w.ID_,w.NAME_,w.ASSIGNEE_,w.PROC_INST_ID_,w.START_TIME_,w.END_TIME_,w.TENANT_ID_",
        (rs, row) -> new WorkflowHistoryPage.Task(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),time(rs,5),time(rs,6),rs.getString(7),rs.getTimestamp(6)==null ? "active" : "completed"));}
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("w.tenant_id",
        Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),"w.definition_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"actorId")),"w.actor_id",
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ended")),"w.ended"), com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-history-instance.list").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public WorkflowHistoryQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this(dataSource,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,java.time.ZoneOffset.UTC),registry,clock,audit);
    }
    public WorkflowHistoryQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence tenantSources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platformSources,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.getJdbcTemplate().setQueryTimeout(5);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(tenantSources,platformSources,proofs,clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }

    public WorkflowHistoryPage<WorkflowHistoryPage.Instance> instances(WorkflowHistoryQuery query) { return query(query, instances()); }
    public WorkflowHistoryPage<WorkflowHistoryPage.Task> tasks(WorkflowHistoryQuery query) { return query(query, tasks()); }
    private <T> WorkflowHistoryPage<T> query(WorkflowHistoryQuery query, Projection<T> projection) {
        Objects.requireNonNull(query);
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("History query must own its snapshot");
        var subject=WorkflowScopeAuthority.current();
        Long actor=subject.actor();
        try { return transaction.execute(status -> {
            var release = releases.readActiveForExecution();
            release.compile(registry, Set.of());
            return sources.execute(subject, projection.action(), projection.resource(), current -> {
                var now = clock.instant();
                var scope = subject.scope();
                var invocation = new PbacExecutionService.Invocation(projection.point(), "active-scope");
                var grants=current.grants();
                boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,projection.action(),projection.resource(),grants,release.policies());
                if (current.grants().isEmpty() || !hasPolicy) {
                    audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                        new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                    throw new AccessDeniedException("History query requires current grant and policy");
                }

                var request = new PolicyModel.Request(actor.toString(), scope, scope, projection.action(),
                    projection.resource(), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString())), now);
                var expires = now.plusSeconds(5);
                if (current.validUntil().isBefore(expires)) expires = current.validUntil();
                var plan = new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), BINDINGS, expires);
                var parameters = new HashMap<String, Object>(plan.parameters());
                parameters.put("queryTenant", subject.engineTenant());
                var predicate = new StringBuilder(plan.predicate());
                if (query.processInstanceId() != null) { predicate.append(" AND BINARY w.PROC_INST_ID_=BINARY :instance"); parameters.put("instance", query.processInstanceId()); }
                if (query.processKey() != null) { predicate.append(" AND BINARY w.PROC_DEF_KEY_=BINARY :processKey"); parameters.put("processKey", query.processKey()); }
                if (query.ended() != null) { predicate.append(" AND w.ended=:ended"); parameters.put("ended",query.ended()); }
                var result = WorkflowQueryRows.read(jdbc, projection.table(), predicate.toString(), parameters,
                    "w.START_TIME_ DESC,w.ID_ ASC", query.page(), query.size(), projection.columns(), projection.mapper());
                audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                    new PolicyModel.Decision(PolicyModel.Outcome.ALLOW, "QUERY_FILTER_REQUIRED", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                Runnable fresh = () -> {
                    if (clock.instant().isBefore(now)) throw new IllegalStateException("Authorization clock regressed");
                    plan.requireFresh(clock.instant());
                };
                fresh.run();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { fresh.run(); }
                });
                return new WorkflowHistoryPage<>(result.rows(), result.total(), query.page(), query.size());
            });
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("History query requires a current authority source", denied);
        }
    }
}
