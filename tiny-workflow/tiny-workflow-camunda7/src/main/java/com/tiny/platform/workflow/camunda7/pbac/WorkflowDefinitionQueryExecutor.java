package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowDefinitionPage;
import com.tiny.platform.workflow.api.WorkflowDefinitionQuery;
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

/** Fenced policy-filtered definition query. No raw Camunda list or client-side authorization fallback. */
public final class WorkflowDefinitionQueryExecutor {
    private static final WorkflowQueryRows.Source TABLE = new WorkflowQueryRows.Source(
        "d.ID_,d.KEY_,d.NAME_,d.VERSION_,d.DEPLOYMENT_ID_,d.TENANT_ID_,d.RESOURCE_NAME_,e.DEPLOY_TIME_,"
            // This is a snapshot-only availability hint. It is not a policy fact or an
            // execution permit: WorkflowProcessStartExecutor rechecks current versions.
            // A locking NOT EXISTS here would scan/lock the tenant without a key index.
            + "NOT EXISTS (SELECT 1 FROM ACT_RE_PROCDEF newer WHERE BINARY newer.TENANT_ID_ <=> BINARY d.TENANT_ID_ AND BINARY newer.KEY_=BINARY d.KEY_ AND (newer.VERSION_>d.VERSION_ OR (newer.VERSION_=d.VERSION_ AND newer.ID_>d.ID_))) AS latest_definition,"
            + "d.TENANT_ID_ AS tenant_id,d.ID_ AS definition_id,d.KEY_ AS process_key,"
            + "CASE WHEN d.SUSPENSION_STATE_=1 THEN 0 WHEN d.SUSPENSION_STATE_=2 THEN 1 ELSE NULL END AS suspended",
        "ACT_RE_PROCDEF", "d",
        " STRAIGHT_JOIN ACT_RE_DEPLOYMENT e FORCE INDEX (PRIMARY) ON e.ID_=d.DEPLOYMENT_ID_ AND e.TENANT_ID_ <=> d.TENANT_ID_",
        "d.TENANT_ID_ <=> :queryTenant");
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("w.tenant_id",
        Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),"w.definition_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),"w.process_key",
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")),"w.suspended"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-definition.list").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public WorkflowDefinitionQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this(dataSource,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,java.time.ZoneOffset.UTC),registry,clock,audit);
    }
    public WorkflowDefinitionQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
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

    public WorkflowDefinitionPage query(WorkflowDefinitionQuery query) {
        Objects.requireNonNull(query);
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Definition query must own its snapshot");
        var subject=WorkflowScopeAuthority.current();
        Long actor=subject.actor();
        try { return transaction.execute(status -> {
            var release = releases.readActiveForExecution();
            var bundle = release.compile(registry, Set.of());
            return sources.execute(subject, ((registry).requireExecutionPoints(Set.of("workflow-definition.list")).action()), ("workflow-definition"), current -> {
                var now = clock.instant();
                var scope = subject.scope();
                var invocation = new PbacExecutionService.Invocation(("workflow-definition.list"), "active-scope");
                var grants=current.grants();
                boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("workflow-definition.list")).action()),("workflow-definition"),grants,release.policies());
                if (current.grants().isEmpty() || !hasPolicy) {
                    audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                        new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                    throw new AccessDeniedException("Definition query requires current grant and policy");
                }

                var request = new PolicyModel.Request(actor.toString(), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-definition.list")).action()),
                    ("workflow-definition"), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString())), now);
                var expires = now.plusSeconds(5);
                if (current.validUntil().isBefore(expires)) expires = current.validUntil();
                var plan = new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), BINDINGS, expires);
                var actionGrants=new HashMap<String,java.util.List<PolicyModel.Grant>>();
                for(String action:java.util.List.of(((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action()),((registry).requireExecutionPoints(Set.of("workflow-definition.delete")).action()),((registry).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()))) {
                    String resource=action.equals(((registry).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()))?("workflow-definition-artifact"):("workflow-definition");
                    try {
                        actionGrants.put(action,sources.execute(subject,action,resource,WorkflowScopeAuthority.Sources::grants));
                    } catch(JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected | AccessDeniedException absent) {actionGrants.put(action,java.util.List.of());}
                }
                var parameters = new HashMap<String, Object>(plan.parameters());
                parameters.put("queryTenant", subject.engineTenant());
                var predicate = new StringBuilder(plan.predicate());
                // Intent only narrows the policy and tenant predicate. Unknown engine states never project as active.
                predicate.append(" AND w.suspended IS NOT NULL");
                if(query.name()!=null) {predicate.append(" AND LOCATE(:name,w.NAME_)>0");parameters.put("name",query.name());}
                if(query.processKey()!=null) {predicate.append(" AND BINARY w.process_key=BINARY :processKey");parameters.put("processKey",query.processKey());}
                var result = WorkflowQueryRows.read(jdbc, TABLE, predicate.toString(), parameters,
                    "w.KEY_ ASC,w.VERSION_ DESC,w.ID_ ASC", query.page(), query.size(),
                    "w.ID_,w.KEY_,w.NAME_,w.VERSION_,w.DEPLOYMENT_ID_,w.TENANT_ID_,w.DEPLOY_TIME_,w.suspended,w.RESOURCE_NAME_,w.latest_definition",
                    (rs,row)->{
                        var actions=new java.util.HashSet<String>();actions.add("view");
                        boolean suspended=rs.getBoolean(8),latest=rs.getBoolean(10);
                        for(String action:java.util.List.of(((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action()),((registry).requireExecutionPoints(Set.of("workflow-definition.delete")).action()),((registry).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()))) {
                            if(action.equals(((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action())) && (suspended || !latest)) continue;
                            boolean artifact=action.equals(((registry).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()));
                            var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
                            if(artifact) {
                                if(rs.getString(5)==null || rs.getString(9)==null || rs.getString(9).isBlank()) continue;
                                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text(rs.getString(5)));
                                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"resourceName")),new PolicyModel.Text(rs.getString(9)));
                            } else {
                                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),new PolicyModel.Text(rs.getString(1)));
                                if(rs.getString(2)!=null && !rs.getString(2).isBlank()) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(rs.getString(2)));
                                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")),new PolicyModel.Flag(suspended));
                            }
                            var actionRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,
                                artifact?("workflow-definition-artifact"):("workflow-definition"),true,facts,clock.instant());
                            var decision=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(actionRequest,
                                actionGrants.get(action),bundle.candidates(actionRequest),bundle.platformConstraints(),Set.of(), plan.validUntil());
                            if(decision.outcome()==PolicyModel.Outcome.ALLOW) actions.add(artifact?"read-xml":action.equals(((registry).requireExecutionPoints(Set.of("workflow-definition.start")).action()))?"start":"delete");
                        }
                        return new WorkflowDefinitionPage.Item(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5),
                            rs.getString(6),rs.getTimestamp(7)==null?null:rs.getTimestamp(7).toInstant().toString(),suspended,actions);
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
                return new WorkflowDefinitionPage(result.rows(), result.total(), query.page(), query.size());
            });
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Definition query requires a current authority source", denied);
        }
    }
}
