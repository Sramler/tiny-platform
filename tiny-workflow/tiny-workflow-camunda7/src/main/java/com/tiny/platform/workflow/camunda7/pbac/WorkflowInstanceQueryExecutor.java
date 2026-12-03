package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowInstancePage;
import com.tiny.platform.workflow.api.WorkflowInstanceQuery;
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

/** Fenced policy-filtered instance query. No raw Camunda list or client-side authorization fallback. */
public final class WorkflowInstanceQueryExecutor {
    private static final WorkflowQueryRows.Source TABLE = new WorkflowQueryRows.Source(
        "t.ID_,t.PROC_DEF_ID_,t.TENANT_ID_,d.KEY_ AS process_key,d.NAME_ AS definition_name,"
            + "t.TENANT_ID_ AS tenant_id,t.PROC_DEF_ID_ AS definition_id,"
            + "CASE WHEN t.SUSPENSION_STATE_=1 THEN 0 WHEN t.SUSPENSION_STATE_=2 THEN 1 ELSE NULL END AS suspended",
        "ACT_RU_EXECUTION", "t",
        " STRAIGHT_JOIN ACT_RE_PROCDEF d FORCE INDEX (PRIMARY) ON d.ID_=t.PROC_DEF_ID_ AND d.TENANT_ID_ <=> t.TENANT_ID_",
        "t.TENANT_ID_ <=> :queryTenant AND t.ID_=t.PROC_INST_ID_ AND t.PARENT_ID_ IS NULL");
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("w.tenant_id",
        Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), "w.definition_id", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), "w.suspended"), com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-instance.activate").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public WorkflowInstanceQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this(dataSource,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,java.time.ZoneOffset.UTC),registry,clock,audit);
    }
    public WorkflowInstanceQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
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

    public WorkflowInstancePage query(WorkflowInstanceQuery query) {
        Objects.requireNonNull(query);
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Instance query must own its snapshot");
        var subject=WorkflowScopeAuthority.current();
        Long actor=subject.actor();
        try { return transaction.execute(status -> {
            var release = releases.readActiveForExecution();
            var bundle = release.compile(registry, Set.of());
            return sources.execute(subject, ((registry).requireExecutionPoints(Set.of("workflow-instance.list")).action()), ("workflow-instance"), current -> {
                var now = clock.instant();
                var scope = subject.scope();
                var invocation = new PbacExecutionService.Invocation(("workflow-instance.list"), "active-scope");
                var grants=current.grants();
                boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("workflow-instance.list")).action()),("workflow-instance"),grants,release.policies());
                if (current.grants().isEmpty() || !hasPolicy) {
                    audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                        new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                    throw new AccessDeniedException("Instance query requires current grant and policy");
                }

                var request = new PolicyModel.Request(actor.toString(), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-instance.list")).action()),
                    ("workflow-instance"), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString())), now);
                var expires = now.plusSeconds(5);
                if (current.validUntil().isBefore(expires)) expires = current.validUntil();
                var plan = new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), BINDINGS, expires);
                var actionGrants = new HashMap<String, java.util.List<PolicyModel.Grant>>();
                for (String action : java.util.List.of(((registry).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()), ((registry).requireExecutionPoints(Set.of("workflow-instance.activate")).action()), ((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action()))) {
                    try {
                        actionGrants.put(action,sources.execute(subject,action,("workflow-instance"),WorkflowScopeAuthority.Sources::grants));
                    } catch(AccessDeniedException absent) {actionGrants.put(action,java.util.List.of());}
                }
                var parameters = new HashMap<String, Object>(plan.parameters());
                parameters.put("queryTenant", subject.engineTenant());
                var predicate = new StringBuilder(plan.predicate());
                // Intent only narrows the policy and tenant predicate. Unknown engine states never project as active.
                predicate.append(" AND w.suspended IS NOT NULL");
                if (query.instanceId() != null) { predicate.append(" AND BINARY w.ID_=BINARY :instance"); parameters.put("instance", query.instanceId()); }
                if (query.processKey() != null) { predicate.append(" AND BINARY w.process_key=BINARY :processKey"); parameters.put("processKey", query.processKey()); }
                if ("active".equals(query.state())) predicate.append(" AND w.suspended=0");
                if ("suspended".equals(query.state())) predicate.append(" AND w.suspended=1");
                var result = WorkflowQueryRows.read(jdbc, TABLE, predicate.toString(), parameters,
                    "w.ID_ ASC", query.page(), query.size(),
                    "w.ID_,w.PROC_DEF_ID_,w.process_key,w.definition_name,w.TENANT_ID_,w.suspended",
                    (rs, row) -> {
                        boolean suspended = rs.getBoolean(6);
                        String definition = rs.getString(2);
                        var actions = new java.util.HashSet<String>(); actions.add("view");
                        if (definition != null && !definition.isBlank()) {
                            var facts = Map.<PolicyModel.Attribute, PolicyModel.Value>of(
                                (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString()),
                                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(definition),
                                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(suspended));
                            for (String action : java.util.List.of(suspended ? ((registry).requireExecutionPoints(Set.of("workflow-instance.activate")).action()) : ((registry).requireExecutionPoints(Set.of("workflow-instance.suspend")).action()), ((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action()))) {
                                var actionRequest = new PolicyModel.Request(actor.toString(), scope, scope, action,
                                    ("workflow-instance"), true, facts, clock.instant());
                                var decision = com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(actionRequest,
                                    actionGrants.get(action), bundle.candidates(actionRequest), bundle.platformConstraints(), Set.of(), plan.validUntil());
                                if (decision.outcome() == PolicyModel.Outcome.ALLOW) actions.add(action.equals(((registry).requireExecutionPoints(Set.of("workflow-instance.delete")).action())) ? "delete" : suspended ? "activate" : "suspend");
                            }
                        }
                        return new WorkflowInstancePage.Item(rs.getString(1), definition, rs.getString(3),
                            rs.getString(4), rs.getString(5), suspended, suspended ? "suspended" : "active", actions);
                    });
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
                return new WorkflowInstancePage(result.rows(), result.total(), query.page(), query.size());
            });
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Instance query requires a current authority source", denied);
        }
    }
}
