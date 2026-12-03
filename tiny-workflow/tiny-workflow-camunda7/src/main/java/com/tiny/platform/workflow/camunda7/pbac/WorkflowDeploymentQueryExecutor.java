package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowDeploymentPage;
import com.tiny.platform.workflow.api.WorkflowDeploymentQuery;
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

/** Fenced policy-filtered deployment query. No raw Camunda list or client-side authorization fallback. */
public final class WorkflowDeploymentQueryExecutor {
    private static final WorkflowQueryRows.Source TABLE = new WorkflowQueryRows.Source(
        "t.ID_,t.NAME_,t.SOURCE_,t.TENANT_ID_,t.DEPLOY_TIME_,"
            + "t.TENANT_ID_ AS tenant_id,t.ID_ AS deployment_id,t.NAME_ AS deployment_name,t.SOURCE_ AS deployment_source",
        "ACT_RE_DEPLOYMENT", "t", "", "t.TENANT_ID_=:queryTenant");
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("w.tenant_id",
        Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),"w.deployment_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),"w.deployment_name",
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),"w.deployment_source"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-deployment.list").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public WorkflowDeploymentQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.getJdbcTemplate().setQueryTimeout(5);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        this.releases = Objects.requireNonNull(releases); this.sources = Objects.requireNonNull(sources);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }

    public WorkflowDeploymentPage query(WorkflowDeploymentQuery query) {
        Objects.requireNonNull(query);
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Deployment query must own its snapshot");
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        Long actor = CurrentActorResolver.resolveUserId(authentication);
        Long tenant = CurrentActorResolver.resolveActiveTenantId(authentication);
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken
                || !"TENANT".equals(TenantContext.getActiveScopeType()) || actor == null || actor <= 0 || tenant == null || tenant <= 0
                || !tenant.equals(TenantContext.getActiveTenantId()) || !tenant.equals(TenantContext.getActiveScopeId())) {
            throw new AccessDeniedException("Authenticated tenant scope required");
        }
        try { return transaction.execute(status -> {
            var release = releases.readActiveForExecution();
            var bundle=release.compile(registry, Set.of());
            return sources.execute(actor, tenant, ((registry).requireExecutionPoints(Set.of("workflow-deployment.list")).action()), current -> {
                var now = clock.instant();
                var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, tenant.toString());
                var invocation = new PbacExecutionService.Invocation(("workflow-deployment.list"), "active-tenant");
                var grants = current.grants().stream().map(g -> new PolicyModel.Grant(
                    "assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId() + ":permission:" + g.permissionId(),
                    "tenant-membership:" + g.membershipId() + ":assignment:" + g.assignmentId(), actor.toString(), scope,
                    g.action(), ("workflow-deployment"), com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("workflow-deployment.list")).action()),("workflow-deployment"),grants,release.policies());
                if (current.grants().isEmpty() || !hasPolicy) {
                    audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                        new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                    throw new AccessDeniedException("Deployment query requires current grant and policy");
                }

                var request = new PolicyModel.Request(actor.toString(), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-deployment.list")).action()),
                    ("workflow-deployment"), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString())), now);
                var expires = now.plusSeconds(5);
                if (current.validUntil().isBefore(expires)) expires = current.validUntil();
                var plan = new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), BINDINGS, expires);
                java.util.List<PolicyModel.Grant> deleteGrants;
                try {
                    deleteGrants=sources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()),deleteSources->deleteSources.grants().stream()
                        .map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                            "tenant-membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,
                            g.action(),("workflow-deployment"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList());
                } catch(JdbcTenantRoleGrantFence.SourceRejected unavailable) { deleteGrants=java.util.List.of(); }
                final var projectedGrants=deleteGrants;
                var parameters = new HashMap<String, Object>(plan.parameters());
                parameters.put("queryTenant", tenant.toString());
                var predicate = new StringBuilder(plan.predicate());
                // Search intent only narrows the policy and trusted tenant boundary.
                if(query.name()!=null) {predicate.append(" AND LOCATE(:name,w.NAME_)>0");parameters.put("name",query.name());}
                if(query.source()!=null) {predicate.append(" AND BINARY w.deployment_source=BINARY :source");parameters.put("source",query.source());}
                var result = WorkflowQueryRows.read(jdbc, TABLE, predicate.toString(), parameters,
                    "w.DEPLOY_TIME_ DESC,w.ID_ ASC", query.page(), query.size(),
                    "w.ID_,w.NAME_,w.SOURCE_,w.TENANT_ID_,w.DEPLOY_TIME_",
                    (rs,row)->{
                        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
                        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId")),new PolicyModel.Text(rs.getString(1)));
                        if(rs.getString(2)!=null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text(rs.getString(2)));
                        if(rs.getString(3)!=null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source")),new PolicyModel.Text(rs.getString(3)));
                        var deleteRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("workflow-deployment.delete")).action()),
                            ("workflow-deployment"),true,facts,clock.instant());
                        var decision=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(deleteRequest,
                            projectedGrants,bundle.candidates(deleteRequest),bundle.platformConstraints(),Set.of(), plan.validUntil());
                        return new WorkflowDeploymentPage.Item(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                            rs.getTimestamp(5)==null?null:rs.getTimestamp(5).toInstant().toString(),
                            decision.outcome()==PolicyModel.Outcome.ALLOW?Set.of("view","delete"):Set.of("view"));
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
                return new WorkflowDeploymentPage(result.rows(), result.total(), query.page(), query.size());
            });
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Deployment query requires a current authority source", denied);
        }
    }
}
