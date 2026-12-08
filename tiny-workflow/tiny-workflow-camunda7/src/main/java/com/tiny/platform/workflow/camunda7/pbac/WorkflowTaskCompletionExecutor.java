package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowTaskContext;
import com.tiny.platform.workflow.api.WorkflowTaskCompletion;
import java.util.function.Function;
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

/** Final tenant task-completion PEP. Authorization and the Camunda command share one fenced transaction. */
public final class WorkflowTaskCompletionExecutor {
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final WorkflowScopeAuthority sources;
    private final DirectAssignmentAuthority directAssignments;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private final TaskService tasks;
    private final WorkflowInstanceStateExecutor instances;

    public WorkflowTaskCompletionExecutor(DataSource dataSource, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, JdbcTenantRoleGrantFence sources, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, TaskService tasks, WorkflowInstanceStateExecutor instances) {
        this(dataSource,manager,releases,sources,null,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(dataSource,java.time.ZoneOffset.UTC),registry,clock,audit,tasks,instances);
    }
    public WorkflowTaskCompletionExecutor(DataSource dataSource,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence sources,com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platform,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs,OperationRegistry registry,
            Clock clock,Consumer<PbacExecutionService.AuditRecord> audit,TaskService tasks, WorkflowInstanceStateExecutor instances) {
        this(dataSource, manager, releases, sources, platform, proofs, registry, clock, audit, tasks, instances,
            new DirectAssignmentAuthority(java.util.List.of()));
    }

    WorkflowTaskCompletionExecutor(DataSource dataSource, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcTenantRoleGrantFence sources, com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence platform,
            com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader proofs, OperationRegistry registry,
            Clock clock, Consumer<PbacExecutionService.AuditRecord> audit, TaskService tasks, WorkflowInstanceStateExecutor instances,
            DirectAssignmentAuthority directAssignments) {
        this.directAssignments = Objects.requireNonNull(directAssignments);
        jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource)); jdbc.setQueryTimeout(5);
        this.releases = Objects.requireNonNull(releases); this.sources = new WorkflowScopeAuthority(Objects.requireNonNull(sources),platform,proofs,clock,registry);
        this.registry = Objects.requireNonNull(registry); this.clock = Objects.requireNonNull(clock);
        this.audit = Objects.requireNonNull(audit); this.tasks = Objects.requireNonNull(tasks);
        this.instances = Objects.requireNonNull(instances);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
    }

    public void complete(String taskId, Map<String, Object> variables) {
        execute(taskId, command -> { command.complete(variables); return null; });
    }

    public <T> T execute(String taskId, Function<WorkflowTaskCompletion, T> operation) {
        Objects.requireNonNull(operation, "operation");
        if (taskId == null || taskId.isBlank() || !taskId.equals(taskId.trim()) || taskId.length() > 64) {
            throw new IllegalArgumentException("Canonical engine task id required");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Workflow completion must own transaction completion");
        }
        var subject=WorkflowScopeAuthority.current();Long actor=subject.actor(),tenant=subject.tenant();
        var invocation = new PbacExecutionService.Invocation(("workflow-task.complete"), taskId);
        try {
            return transaction.execute(status -> {
                var release = releases.readActiveForExecution();
                String action = registry.requireExecutionPoints(Set.of("workflow-task.complete")).action();
                var directDefinitions = directAssignments.definitions(jdbc, subject.engineTenant());
                String directDefinition = directDefinitions.isEmpty() ? null : jdbc.query("""
                    SELECT PROC_DEF_ID_ FROM ACT_RU_TASK
                    WHERE BINARY ID_=BINARY ? AND TENANT_ID_ <=> ? AND BINARY ASSIGNEE_=BINARY ?
                    """, (rs, row) -> rs.getString(1), taskId, subject.engineTenant(), actor.toString()).stream()
                    .filter(Objects::nonNull).filter(directDefinitions::contains).findFirst().orElse(null);
                var candidate = directDefinition == null
                    ? directAssignments.candidates(jdbc, subject, directDefinitions, clock.instant(), taskId, false)
                        .stream().findFirst().orElse(null) : null;
                Runnable checkEnded = () -> {
                    if (directAssignments.maySeeEndedTask(jdbc, subject, directDefinitions, action, taskId, clock.instant(), release)) {
                        throw new com.tiny.platform.workflow.api.WorkflowTaskEnded();
                    }
                };
                Function<WorkflowScopeAuthority.Sources, T> complete = currentSources -> {
                    var identities=jdbc.queryForList("SELECT PROC_INST_ID_ FROM ACT_RU_TASK WHERE BINARY ID_=BINARY ?",taskId);
                    if (identities.size() != 1 || !(identities.getFirst().get("PROC_INST_ID_") instanceof String rootId)) {
                        checkEnded.run();
                        throw new AccessDeniedException("Process-backed task required");
                    }
                    // Every mutation orders root before task/request, including engine deletion.
                    if (jdbc.queryForList("SELECT ID_ FROM ACT_RU_EXECUTION WHERE BINARY ID_=BINARY ? AND ID_=PROC_INST_ID_ AND PARENT_ID_ IS NULL FOR UPDATE", rootId).size() != 1) {
                        checkEnded.run();
                        throw new AccessDeniedException("Exact task root required");
                    }
                    var rows = jdbc.query("SELECT TENANT_ID_, ASSIGNEE_, SUSPENSION_STATE_, PROC_DEF_ID_, NAME_, TASK_DEF_KEY_, PROC_INST_ID_ FROM ACT_RU_TASK WHERE ID_=? FOR UPDATE",
                        (rs, row) -> new TaskFacts(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), rs.getString(7)), taskId);
                    if (rows.isEmpty()) checkEnded.run();
                    if (rows.size() != 1 || !Objects.equals(subject.engineTenant(),rows.getFirst().tenantId())) {
                        throw new AccessDeniedException("Task absent or outside active tenant");
                    }
                    var task = rows.getFirst();
                    boolean candidateCompletion = candidate != null && task.assignee() == null;
                    if (task.suspensionState() != 1
                            || (!candidateCompletion && !Long.toString(actor).equals(task.assignee()))) {
                        throw new AccessDeniedException("Only the active task assignee may complete this task");
                    }
                    if (task.definitionId() == null || task.processInstanceId() == null) {
                        throw new AccessDeniedException("Process-backed task required");
                    }
                    var definitions = jdbc.query("SELECT KEY_, TENANT_ID_ FROM ACT_RE_PROCDEF WHERE ID_=? FOR SHARE",
                        (rs, row) -> new Definition(rs.getString(1), rs.getString(2)), task.definitionId());
                    if (definitions.size() != 1 || definitions.getFirst().key() == null
                            || definitions.getFirst().key().isBlank()
                            || !Objects.equals(task.tenantId(),definitions.getFirst().tenantId())) {
                        throw new AccessDeniedException("Task definition absent or outside active tenant");
                    }
                    if (directDefinition != null && (!directDefinition.equals(task.definitionId())
                            || !directAssignments.owns(definitions.getFirst().key(), task.definitionId(), task.tenantId()))) {
                        throw new AccessDeniedException("Direct assignment workflow changed");
                    }
                    if (candidate != null && (!candidateCompletion
                            || !candidate.definitionId().equals(task.definitionId())
                            || !directAssignments.owns(definitions.getFirst().key(), task.definitionId(), task.tenantId())
                            || !directAssignments.candidates(jdbc, subject, directDefinitions, clock.instant(), taskId, true).contains(candidate))) {
                        throw new AccessDeniedException("Candidate role assignment changed");
                    }
                    var scope = subject.scope();
                    var facts = new HashMap<PolicyModel.Attribute, PolicyModel.Value>();
                    facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId"), new PolicyModel.Text(taskId));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new PolicyModel.Text(Long.toString(actor)));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned")), new PolicyModel.Flag(candidateCompletion));
                    facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended")), new PolicyModel.Flag(false));
                    if (task.assignee() != null) facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "assigneeId"),
                        new PolicyModel.Text(task.assignee()));
                    if (task.definitionId() != null) facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")), new PolicyModel.Text(task.definitionId()));
                    var now = clock.instant();
                    var grants = currentSources.grants();
                    var request = new PolicyModel.Request(Long.toString(actor), scope, scope, ((registry).requireExecutionPoints(Set.of("workflow-task.complete")).action()),
                        ("workflow-task"), true, facts, now);
                    var snapshot = new PbacExecutionService.Snapshot(taskId, request, grants,
                        release.compile(registry, Set.of()), release.epoch(), now, currentSources.validUntil());
                    var pep = new PbacExecutionService(registry, ignored -> snapshot, clock, audit, Map.of());
                    var context = new WorkflowTaskContext(taskId, task.name(), task.taskDefinitionKey(), task.processInstanceId(),
                        task.definitionId(), definitions.getFirst().key(), task.tenantId());
                    // The command cannot escape the PEP or be used for another task or thread.
                    Thread owner = Thread.currentThread();
                    class Command implements WorkflowTaskCompletion {
                        boolean active = true;
                        boolean completed;
                        boolean failed;
                        boolean approvalActive;
                        String approvalStamp;
                        private void requireActive() {
                            if (!active || Thread.currentThread() != owner
                                    || !TransactionSynchronizationManager.isActualTransactionActive()) {
                                throw new IllegalStateException("Completion command outside authorized callback");
                            }
                        }
                        public WorkflowTaskContext context() { requireActive(); return context; }
                        public boolean hasRemainingTasks() {
                            requireActive();
                            if (!completed || failed) {
                                failed=true;status.setRollbackOnly();
                                throw new IllegalStateException("Task command must succeed before reading remaining tasks");
                            }
                            try {
                                return !jdbc.query("SELECT ID_ FROM ACT_RU_TASK WHERE TENANT_ID_ <=> ? AND BINARY PROC_INST_ID_=BINARY ? LIMIT 1 FOR SHARE",
                                    (rs,row)->rs.getString(1), task.tenantId(),task.processInstanceId()).isEmpty();
                            } catch (RuntimeException | Error failure) { failed=true;status.setRollbackOnly();throw failure; }
                        }
                        public void terminateInstance() {
                            requireActive();
                            if (completed) { failed = true; status.setRollbackOnly(); throw new IllegalStateException("Task command already consumed"); }
                            completed = true;
                            try {
                                if(!approvalActive||approvalStamp==null)throw new AccessDeniedException("Native approval callback required for rejection");
                                instances.rejectFromTask(taskId,task.definitionId(),task.processInstanceId(),subject,approvalStamp,()->{
                                    requireActive();if(!approvalActive||failed)throw new IllegalStateException("Approval termination escaped authorized callback");
                                });
                            }
                            catch (RuntimeException | Error failure) { failed = true; status.setRollbackOnly(); throw failure; }
                        }
                        public void complete(Map<String, Object> variables) {
                            requireActive();
                            if (completed) { failed = true; status.setRollbackOnly(); throw new IllegalStateException("Task command already consumed"); }
                            completed = true;
                            try {
                                if (candidateCompletion) {
                                    var assignment = new AuthorizedWorkflowTask.Decision(AuthorizedWorkflowTask.Operation.ASSIGN_CANDIDATE,
                                        actor, subject.tenant(), taskId, task.processInstanceId(), Map.of());
                                    AuthorizedWorkflowTask.execute(assignment, () -> tasks.claim(taskId, Long.toString(actor)));
                                }
                                var decision = new AuthorizedWorkflowTask.Decision(AuthorizedWorkflowTask.Operation.COMPLETE,
                                    actor,subject.tenant(),taskId,task.processInstanceId(),variables);
                                AuthorizedWorkflowTask.execute(decision,() -> tasks.complete(taskId,decision.variables()));
                            }
                            catch (RuntimeException | Error failure) { failed = true; status.setRollbackOnly(); throw failure; }
                        }
                    }
                    var command = new Command();
                    T result;
                    try { result = pep.execute(invocation, () -> sources.business(subject,task.definitionId(),task.processInstanceId(),
                        com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.APPROVE,jdbc,registry,release.compile(registry,Set.of()),release.epoch(),audit,()->{
                            if(com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,context.processDefinitionKey()).isPresent()){
                                command.approvalStamp=sources.authorityStamp(subject,task.definitionId(),task.processInstanceId(),context.processDefinitionKey(),
                                    com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.APPROVE,release.epoch(),currentSources);
                                command.approvalActive=true;
                            }
                            try{return operation.apply(command);}finally{command.approvalActive=false;}
                        })); }
                    finally { command.active = false; }
                    if (command.failed) throw new IllegalStateException("Task command failure cannot be swallowed");
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (clock.instant().isBefore(now) || (candidateCompletion && !clock.instant().isBefore(currentSources.validUntil()))) {
                                throw new IllegalStateException("Authorization snapshot expired");
                            }
                        }
                    });
                    return result;
                };
                if (directDefinition == null && candidate == null) {
                    checkEnded.run();
                    return sources.execute(subject, action, "workflow-task", complete);
                }
                var now = clock.instant();
                var deadline = now.plusSeconds(5);
                var expires = candidate == null ? deadline : candidate.expiresBy(deadline);
                return complete.apply(new WorkflowScopeAuthority.Sources(java.util.List.of(
                    candidate == null ? directAssignments.grant(subject, action, directDefinition, taskId, now, expires)
                        : directAssignments.candidateGrant(subject, action, candidate, now, expires)), expires));
            });
        } catch (JdbcTenantRoleGrantFence.SourceRejected | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected denied) {
            throw new AccessDeniedException("Task completion requires a current authority source", denied);
        }
    }
    private record Definition(String key, String tenantId) {}
    private record TaskFacts(String tenantId, String assignee, int suspensionState, String definitionId,
            String name, String taskDefinitionKey, String processInstanceId) {}
}
