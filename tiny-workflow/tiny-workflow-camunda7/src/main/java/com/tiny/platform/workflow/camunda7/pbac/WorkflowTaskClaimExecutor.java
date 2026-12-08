package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.camunda.bpm.engine.TaskService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Final tenant claim PEP. Policy, source and task locks span the engine command and commit. */
public final class WorkflowTaskClaimExecutor {
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final TaskService tasks;

    public WorkflowTaskClaimExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, TaskService tasks) {
        this(dataSource, manager, releases, sources, null,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource, java.time.ZoneId.of("UTC")), registry, clock, audit, tasks);
    }
    public WorkflowTaskClaimExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence tenantSources,
            com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platformSources,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, TaskService tasks) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(tenantSources, platformSources, proofs, clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock);
        this.audit = Objects.requireNonNull(audit); this.tasks = Objects.requireNonNull(tasks);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public void claim(String taskId) {
        if (taskId == null || taskId.isBlank() || !taskId.equals(taskId.trim()) || taskId.length() > 64) {
            throw new IllegalArgumentException("Canonical engine task id required");
        }
        // This method owns commit: joining another transaction would permit catching a denial.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Workflow claim must own transaction completion");
        }
        var subject = WorkflowScopeAuthority.current();
        Long actor = subject.actor();
        var invocation = new PbacExecutionService.Invocation(("workflow-task.claim"), taskId);
        try {
            transaction.executeWithoutResult(status -> {
                var release = releases.readActiveForExecution();
                sources.execute(subject, ((registry).requireExecutionPoints(Set.of("workflow-task.claim")).action()), ("workflow-task"), currentSources -> {
                    // Current locking read fences claim/transfer/complete and bypasses an older RR snapshot.
                    var rows = jdbc.query("SELECT TENANT_ID_, ASSIGNEE_, SUSPENSION_STATE_, PROC_DEF_ID_, PROC_INST_ID_ FROM ACT_RU_TASK WHERE ID_=? FOR UPDATE",
                        (rs, row) -> new TaskFacts(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5)), taskId);
                    if (rows.size() != 1 || !Objects.equals(subject.engineTenant(), rows.getFirst().tenantId())) {
                        throw new AccessDeniedException("Task absent or outside active tenant");
                    }
                    var task = rows.getFirst();
                    if (task.assignee() != null || task.suspensionState() != 1) {
                        throw new AccessDeniedException("Only an active unassigned task may be claimed");
                    }
                    var scope = subject.scope();
                    var facts = new HashMap<PolicyModel.Attribute, PolicyModel.Value>();
                    facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId"), new PolicyModel.Text(taskId));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(Long.toString(actor)));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")), new PolicyModel.Flag(true));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(false));
                    if (task.definitionId() != null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(task.definitionId()));
                    var now = clock.instant();
                    var grants = currentSources.grants();
                    var request = new PolicyModel.Request(Long.toString(actor), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-task.claim")).action()),
                        ("workflow-task"), true, facts, now);
                    var snapshot = new PbacExecutionService.Snapshot(taskId, request, grants,
                        release.compile(registry, Set.of()), release.epoch(), now, currentSources.validUntil());
                    var pep = new PbacExecutionService(registry, ignored -> snapshot, clock, audit, Map.of());
                    pep.execute(invocation, () -> sources.business(subject, task.definitionId(), task.instanceId(),
                        com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.APPROVE,
                        jdbc, registry, release.compile(registry, Set.of()), release.epoch(), audit,
                        () -> {
                            AuthorizedWorkflowTask.execute(new AuthorizedWorkflowTask.Decision(
                                AuthorizedWorkflowTask.Operation.CLAIM,actor,subject.tenant(),taskId,task.instanceId(),Map.of()),
                                () -> tasks.claim(taskId,Long.toString(actor)));
                            return null;
                        }));
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (clock.instant().isBefore(now)) throw new IllegalStateException("Authorization clock regressed");
                        }
                    });
                    return null;
                });
            });
        } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Task claim requires a current authority source", denied);
        }
    }
    private record TaskFacts(String tenantId, String assignee, int suspensionState, String definitionId, String instanceId) {}
}
