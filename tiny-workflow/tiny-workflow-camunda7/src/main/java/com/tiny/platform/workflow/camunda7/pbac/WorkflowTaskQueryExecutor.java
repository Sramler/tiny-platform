package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowTaskPage;
import com.tiny.platform.workflow.api.WorkflowTaskQuery;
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

/** Fenced policy-filtered task query. No raw Camunda list or client-side authorization fallback. */
public final class WorkflowTaskQueryExecutor {
    private static final WorkflowQueryRows.Source TABLE = new WorkflowQueryRows.Source(
        "t.*, t.ID_ AS task_id, t.TENANT_ID_ AS tenant_id, t.ASSIGNEE_ AS assignee_id, t.PROC_DEF_ID_ AS definition_id, (t.ASSIGNEE_ IS NULL) AS unassigned, "
            + "CASE WHEN t.SUSPENSION_STATE_=1 THEN 0 WHEN t.SUSPENSION_STATE_=2 THEN 1 ELSE NULL END AS suspended",
        "ACT_RU_TASK", "t", "", "t.TENANT_ID_ <=> :queryTenant");
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("w.tenant_id",
        Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"taskId"), "w.task_id", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId")), "w.assignee_id", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), "w.definition_id",
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")), "w.unassigned", (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), "w.suspended"), com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("workflow-task.claim").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final DirectAssignmentAuthority directAssignments;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;

    public WorkflowTaskQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this(dataSource, manager, releases, sources, null,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, java.time.ZoneOffset.UTC), registry, clock, audit);
    }
    public WorkflowTaskQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence tenantSources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platformSources,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this(dataSource, manager, releases, tenantSources, platformSources, proofs, registry, clock, audit,
            new DirectAssignmentAuthority(java.util.List.of()));
    }

    WorkflowTaskQueryExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence tenantSources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platformSources,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, DirectAssignmentAuthority directAssignments) {
        this.directAssignments = Objects.requireNonNull(directAssignments);
        jdbc = new NamedParameterJdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.getJdbcTemplate().setQueryTimeout(5);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(tenantSources, platformSources, proofs, clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }

    public WorkflowTaskPage query(WorkflowTaskQuery query) {
        Objects.requireNonNull(query);
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Task query must own its snapshot");
        var subject = WorkflowScopeAuthority.current();
        Long actor = subject.actor();
        try { return transaction.execute(status -> {
            var release = releases.readActiveForExecution();
            var bundle = release.compile(registry, Set.of());
            String listAction = registry.requireExecutionPoints(Set.of("workflow-task.list")).action();
            boolean personalInbox = directAssignments.enabled() && "assigned".equals(query.status())
                && actor.toString().equals(query.assignee());
            var directDefinitions = personalInbox
                ? directAssignments.definitions(jdbc.getJdbcTemplate(), subject.engineTenant()) : java.util.List.<String>of();
            if (personalInbox && directDefinitions.isEmpty()) {
                return new WorkflowTaskPage(java.util.List.of(), 0, query.page(), query.size());
            }
            var candidates = directAssignments.candidates(jdbc.getJdbcTemplate(), subject,
                directDefinitions, clock.instant(), null, false);
            java.util.function.Function<WorkflowScopeAuthority.Sources, WorkflowTaskPage> read = current -> {
                var now = clock.instant();
                var scope = subject.scope();
                var invocation = new PbacExecutionService.Invocation(("workflow-task.list"), "active-scope");
                var grants = current.grants();
                boolean hasPolicy = com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("workflow-task.list")).action()),("workflow-task"),grants,release.policies());
                if (current.grants().isEmpty() || !hasPolicy) {
                    audit.accept(new PbacExecutionService.AuditRecord(invocation, actor.toString(), scope,
                        new PolicyModel.Decision(PolicyModel.Outcome.DENY, "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()), release.epoch(), now));
                    throw new AccessDeniedException("Task query requires current grant and policy");
                }

                var request = new PolicyModel.Request(actor.toString(), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-task.list")).action()),
                    ("workflow-task"), true, Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString())), now);
                var expires = now.plusSeconds(5);
                if (current.validUntil().isBefore(expires)) expires = current.validUntil();
                var plan = new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), BINDINGS, expires);
                var actionGrants = new HashMap<String, java.util.List<PolicyModel.Grant>>();
                if (!directDefinitions.isEmpty()) {
                    String completeAction = registry.requireExecutionPoints(Set.of("workflow-task.complete")).action();
                    var validUntil = expires;
                    actionGrants.put(completeAction, java.util.stream.Stream.concat(
                        directDefinitions.stream().map(id -> directAssignments.grant(subject, completeAction, id, null, now, validUntil)),
                        candidates.stream().map(candidate -> directAssignments.candidateGrant(subject, completeAction, candidate, now, validUntil)))
                        .toList());
                } else for (String action : java.util.List.of(((registry).requireExecutionPoints(Set.of("workflow-task.claim")).action()), ((registry).requireExecutionPoints(Set.of("workflow-task.complete")).action()))) {
                    try {
                        actionGrants.put(action, sources.execute(subject, action, ("workflow-task"), WorkflowScopeAuthority.Sources::grants));
                    } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected | AccessDeniedException absent) { actionGrants.put(action, java.util.List.of()); }
                }
                var parameters = new HashMap<String, Object>(plan.parameters());
                parameters.put("queryTenant", subject.engineTenant());
                var predicate = new StringBuilder(plan.predicate());
                // These intent filters can only narrow the mandatory authorization predicate.
                if (query.name() != null) { predicate.append(" AND LOCATE(:name,w.NAME_)>0"); parameters.put("name", query.name()); }
                if (query.processInstanceId() != null) { predicate.append(" AND BINARY w.PROC_INST_ID_=BINARY :instance"); parameters.put("instance", query.processInstanceId()); }
                if (!personalInbox && query.assignee() != null) { predicate.append(" AND BINARY w.ASSIGNEE_=BINARY :assignee"); parameters.put("assignee", query.assignee()); }
                if (!personalInbox && "assigned".equals(query.status())) predicate.append(" AND w.ASSIGNEE_ IS NOT NULL");
                if ("unassigned".equals(query.status())) predicate.append(" AND w.ASSIGNEE_ IS NULL");
                var result = WorkflowQueryRows.read(jdbc, TABLE, predicate.toString(), parameters,
                    "w.CREATE_TIME_ DESC,w.ID_ ASC", query.page(), query.size(),
                    "w.ID_,w.NAME_,w.ASSIGNEE_,w.CREATE_TIME_,w.DUE_DATE_,w.PRIORITY_,w.PROC_INST_ID_,w.TENANT_ID_,w.PROC_DEF_ID_,w.SUSPENSION_STATE_",
                    (rs, row) -> {
                        var actions = new java.util.HashSet<String>(); actions.add("view");
                        String assignee = rs.getString(3), definition = rs.getString(9);
                        int state = rs.getInt(10);
                        if (state == 1 && definition != null && !definition.isBlank()
                                && (assignee == null || actor.toString().equals(assignee))) {
                            boolean claim = assignee == null && !personalInbox;
                            String action = claim ? ((registry).requireExecutionPoints(Set.of("workflow-task.claim")).action()) : ((registry).requireExecutionPoints(Set.of("workflow-task.complete")).action());
                            var facts = new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId"), new PolicyModel.Text(rs.getString(1)));
                            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(actor.toString()));
                            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(definition));
                            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")), new PolicyModel.Flag(assignee == null));
                            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(false));
                            if (assignee != null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId")), new PolicyModel.Text(assignee));
                            var actionRequest = new PolicyModel.Request(actor.toString(), scope, scope, action,
                                ("workflow-task"), true, facts, clock.instant());
                            var decision = com.tiny.platform.accesscontrol.application.pbac.TrustedRiskDecisions.evaluate(actionRequest,
                                actionGrants.get(action), bundle.candidates(actionRequest), bundle.platformConstraints(), Set.of(), plan.validUntil());
                            if (decision.outcome() == PolicyModel.Outcome.ALLOW) actions.add(claim ? "claim" : "complete");
                        }
                        // The decision set is process metadata; the resolver fills it once the owning
                        // process definition is known. Never derived here, so no policy is duplicated.
                        return new WorkflowTaskPage.Item(rs.getString(1), rs.getString(2), assignee,
                            rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant().toString(),
                            rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant().toString(), rs.getInt(6), rs.getString(7), rs.getString(8), actions,
                            definitionKey(definition), java.util.List.of());
                    });
                for (var row : result.rows()) {
                    if (personalInbox && row.assignee().isEmpty()
                            && directAssignments.candidates(jdbc.getJdbcTemplate(), subject, directDefinitions,
                                clock.instant(), row.id(), true).isEmpty()) {
                        throw new AccessDeniedException("Candidate role assignment changed");
                    }
                }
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
                return new WorkflowTaskPage(result.rows(), result.total(), query.page(), query.size());
            };
            if (directDefinitions.isEmpty()) return sources.execute(subject, listAction, "workflow-task", read);
            var now = clock.instant();
            var expires = now.plusSeconds(5);
            return read.apply(new WorkflowScopeAuthority.Sources(java.util.stream.Stream.concat(
                directDefinitions.stream().map(id -> directAssignments.grant(subject, listAction, id, null, now, expires)),
                candidates.stream().map(candidate -> directAssignments.candidateGrant(subject, listAction, candidate, now, expires)))
                .toList(), expires));
        }); } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Task query requires a current authority source", denied);
        }
    }

    /** Camunda definition ids are {@code key:version:uuid}; the key itself never contains a colon. */
    private static String definitionKey(String definitionId) {
        int separator = definitionId == null ? -1 : definitionId.indexOf(':');
        return separator <= 0 ? "" : definitionId.substring(0, separator);
    }
}
