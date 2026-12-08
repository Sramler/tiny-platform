package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.workflow.api.WorkflowDirectAssignment;
import com.tiny.platform.workflow.api.WorkflowTaskDecisionSource;
import com.tiny.platform.workflow.camunda7.pbac.AuthorizedWorkflowTask;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.TaskService;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.DelegateTask;
import org.camunda.bpm.engine.delegate.ExecutionListener;
import org.camunda.bpm.engine.delegate.TaskListener;
import org.camunda.bpm.engine.repository.ProcessDefinition;
import org.camunda.bpm.engine.task.Task;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The export module authorizes the document command before entering this engine adapter. */
@Component("demoUsageApprovalWorkflow")
public final class DemoUsageApprovalWorkflowAdapter implements DemoUsageApprovalWorkflow, ExecutionListener, TaskListener, WorkflowDirectAssignment, RoleAssignmentEffects.WorkflowCandidateRoles, WorkflowTaskDecisionSource {
    private static final String KEY = "tiny_demo_usage_approval";
    private static final String REVIEW = "review";
    private static final String WAITING = "awaitSubmission";
    private static final String WAITING_AFTER_RETURN = "awaitResubmission";
    private static final String WITHDRAW_MESSAGE = "demo_usage_document_withdraw";
    private static final String RETURN_WITHDRAW_MESSAGE = "demo_usage_document_withdraw_returned";
    private static final String LEGACY_RESOURCE = "processes/demo-usage-approval-legacy.xml";
    private static final String DECISION = "documentDecision";
    private static final String RESOURCE = "processes/demo-usage-approval.bpmn";
    // The approved designer deployment is pinned by its exact BPMN bytes.
    private static final String REVIEWED_RESOURCE = "processes/demo-usage-approval-reviewed.xml";
    private static final String RETURN_WITHDRAW_RESOURCE = "processes/demo-usage-approval-return-withdraw.xml";
    // The only reviewer decisions a document in PENDING_REVIEW offers a non-applicant
    // (DemoUsageDocument.Status.transitions). Values are Transition enum names, so the
    // submitted variable, the BPMN gateway condition and the recorded history share one vocabulary.
    private static final java.util.List<Transition> REVIEW_DECISIONS =
            java.util.List.of(Transition.APPROVE, Transition.RETURN);

    private final ObjectProvider<RuntimeService> runtime;
    private final ObjectProvider<HistoryService> history;
    private final ObjectProvider<TaskService> tasks;
    private final ObjectProvider<RepositoryService> repository;
    private final ObjectProvider<IdentityService> identity;
    private final ObjectProvider<DemoUsageApprovalWriteback> documents;
    private final Environment settings;
    private final ThreadLocal<Invocation> active = new ThreadLocal<>();

    DemoUsageApprovalWorkflowAdapter(ObjectProvider<RuntimeService> runtime, ObjectProvider<HistoryService> history,
                                     ObjectProvider<TaskService> tasks,
                                     ObjectProvider<RepositoryService> repository, ObjectProvider<IdentityService> identity,
                                     ObjectProvider<DemoUsageApprovalWriteback> documents, Environment settings) {
        this.runtime = runtime;
        this.history = history;
        this.tasks = tasks;
        this.repository = repository;
        this.identity = identity;
        this.documents = documents;
        this.settings = settings;
    }

    @Override
    public Optional<Diagram> diagram(Long tenantId, long documentId, String instanceId) {
        var historical = history.getIfAvailable();
        var models = repository.getIfAvailable();
        if (historical == null || models == null) return Optional.empty();
        String tenant = tenantId == null ? null : tenantId.toString();
        var instance = historical.createHistoricProcessInstanceQuery().processInstanceId(instanceId).singleResult();
        if (instance == null || !Objects.equals(tenant, instance.getTenantId())
                || !businessKey(tenant, documentId).equals(instance.getBusinessKey())) return Optional.empty();
        var definition = models.createProcessDefinitionQuery().processDefinitionId(instance.getProcessDefinitionId()).singleResult();
        if (definition == null || !KEY.equals(definition.getKey())
                || !Objects.equals(tenant, definition.getTenantId())) return Optional.empty();
        try (var deployed = models.getResourceAsStream(definition.getDeploymentId(), definition.getResourceName())) {
            if (deployed == null) return Optional.empty();
            return Optional.of(new Diagram(definition.getId(), definition.getVersion(),
                    new String(deployed.readAllBytes(), StandardCharsets.UTF_8)));
        } catch (IOException failure) {
            throw new IllegalStateException("Document approval model cannot be read", failure);
        }
    }

    private static String businessKey(String tenant, long documentId) {
        return "demo-usage:" + (tenant == null ? "platform" : tenant) + ":" + documentId;
    }

    @Override
    public Optional<Result> open(Long tenantId, long documentId, long actorId) {
        requireOwningTransaction();
        if (runtime.getIfAvailable() == null) return Optional.empty();
        String tenant = Objects.toString(tenantId, null);
        var model = findDefinition(tenant);
        if (model.isEmpty() || !verifyDefinition(model.get(), tenant)) return Optional.empty();
        var command = new Command(tenantId, documentId, actorId, null, Transition.OPEN_DOCUMENT, null);
        return Optional.of(execute(command, (engine, invocation) -> {
            var instance = start(engine, invocation, model.get());
            waitingExecution(engine, instance.getId());
            return new Result(instance.getId(), Status.OPEN, true);
        }));
    }

    @Override
    public void discard(Long tenantId, long documentId, long actorId, String instanceId) {
        var command = new Command(tenantId, documentId, actorId, instanceId, Transition.OPEN_DOCUMENT, null);
        execute(command, (engine, invocation) -> {
            var instance = boundInstance(engine, invocation);
            if (!verifyDefinition(repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()), invocation.tenant)) {
                throw rejected();
            }
            engine.signal(waitingExecution(engine, instanceId), Map.of("documentDiscard", true));
            if (engine.createProcessInstanceQuery().processInstanceId(instanceId).count() != 0) throw rejected();
            return null;
        });
    }

    @Override
    public boolean canWithdrawReturned(Long tenantId, long documentId, String instanceId) {
        var engine = runtime.getIfAvailable();
        if (engine == null) return false;
        String tenant = Objects.toString(tenantId, null);
        var instance = engine.createProcessInstanceQuery().processInstanceId(instanceId)
                .processDefinitionKey(KEY).processInstanceBusinessKey(businessKey(tenant, documentId)).singleResult();
        if (instance == null || !Objects.equals(tenant, instance.getTenantId())) return false;
        try {
            if (!verifyDefinition(repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()), tenant)) {
                return false;
            }
        } catch (AccessDeniedException unavailable) {
            return false;
        }
        return engine.createExecutionQuery().processInstanceId(instanceId)
                .messageEventSubscriptionName(RETURN_WITHDRAW_MESSAGE).count() == 1;
    }

    @Override
    public Result advance(Command command) {
        if (command.transition() != Transition.SUBMIT && command.transition() != Transition.WITHDRAW) throw rejected();
        return execute(command, (engine, invocation) -> {
            if (command.transition() == Transition.SUBMIT) return submit(engine, invocation);
            var instance = boundInstance(engine, invocation);
            boolean lifecycle = verifyDefinition(repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()), invocation.tenant);
            if (lifecycle) {
                var returned = engine.createExecutionQuery().processInstanceId(instance.getId())
                        .messageEventSubscriptionName(RETURN_WITHDRAW_MESSAGE).singleResult();
                if (returned != null) {
                    invocation.interruptingReview = true;
                    engine.messageEventReceived(RETURN_WITHDRAW_MESSAGE, returned.getId());
                    if (invocation.outcome != Status.OPEN) throw rejected();
                    waitingExecution(engine, instance.getId());
                    return new Result(instance.getId(), Status.OPEN, true);
                }
            }
            var task = reviewTask(instance.getId(), invocation.tenant);
            invocation.taskId = task.getId();
            if (lifecycle) {
                var subscription = engine.createExecutionQuery().processInstanceId(instance.getId())
                        .messageEventSubscriptionName(WITHDRAW_MESSAGE).singleResult();
                if (subscription == null) throw rejected();
                invocation.interruptingReview = true;
                engine.messageEventReceived(WITHDRAW_MESSAGE, subscription.getId());
            } else {
                tasks.getObject().complete(task.getId(), Map.of(DECISION, Transition.WITHDRAW.name()));
            }
            if (invocation.outcome != Status.OPEN) throw rejected();
            if (lifecycle) waitingExecution(engine, instance.getId());
            else if (engine.createProcessInstanceQuery().processInstanceId(instance.getId()).count() != 0) throw rejected();
            return new Result(instance.getId(), Status.OPEN, lifecycle);
        });
    }

    private Result submit(RuntimeService engine, Invocation invocation) {
        var command = invocation.command;
        Long role = command.tenantId() == null
                ? settings.getProperty("tiny.export.demo.approval.platform-candidate-role-id", Long.class) : null;
        if (role != null && role <= 0) throw rejected();
        if (role == null) invocation.reviewer = configuredReviewer(command);
        var model = command.instanceId() == null ? definition(invocation.tenant) : null;
        var instance = model == null ? boundInstance(engine, invocation) : start(engine, invocation, model);
        var boundModel = model == null ? repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()) : model;
        boolean lifecycle = verifyDefinition(boundModel, invocation.tenant);
        if (command.instanceId() != null && !lifecycle) throw rejected();
        if (lifecycle) engine.signal(submissionExecution(engine, instance.getId()), Map.of("documentDiscard", false));
        var task = reviewTask(instance.getId(), invocation.tenant);
        if (task.getAssignee() != null) throw rejected();
        invocation.taskId = task.getId();
        if (command.documentName() != null && !command.documentName().isBlank()) {
            task.setName(command.documentName());
            tasks.getObject().saveTask(task);
        }
        if (role != null) {
            tasks.getObject().setOwner(task.getId(), Long.toString(command.actorId()));
            tasks.getObject().addCandidateGroup(task.getId(), "platform-role:" + role);
        } else {
            tasks.getObject().setAssignee(task.getId(), invocation.reviewer);
            if (!invocation.reviewer.equals(reviewTask(instance.getId(), invocation.tenant).getAssignee())) throw rejected();
        }
        return new Result(instance.getId(), Status.PENDING_REVIEW, lifecycle);
    }

    private org.camunda.bpm.engine.runtime.ProcessInstance start(RuntimeService engine, Invocation invocation, ProcessDefinition model) {
        if (engine.createProcessInstanceQuery().processDefinitionKey(KEY)
                .processInstanceBusinessKey(invocation.key).count() != 0) throw rejected();
        var instance = engine.createProcessInstanceById(model.getId()).businessKey(invocation.key).execute();
        if (!invocation.started) throw rejected();
        return instance;
    }

    private org.camunda.bpm.engine.runtime.ProcessInstance boundInstance(RuntimeService engine, Invocation invocation) {
        if (invocation.command.instanceId() == null) throw rejected();
        var instance = engine.createProcessInstanceQuery().processInstanceId(invocation.command.instanceId())
                .processDefinitionKey(KEY).processInstanceBusinessKey(invocation.key).singleResult();
        if (instance == null || !Objects.equals(invocation.tenant, instance.getTenantId())) throw rejected();
        return instance;
    }

    private static String waitingExecution(RuntimeService engine, String instanceId) {
        var execution = engine.createExecutionQuery().processInstanceId(instanceId).activityId(WAITING).singleResult();
        if (execution == null) throw rejected();
        return execution.getId();
    }

    private static String submissionExecution(RuntimeService engine, String instanceId) {
        var returned = engine.createExecutionQuery().processInstanceId(instanceId)
                .activityId(WAITING_AFTER_RETURN).singleResult();
        return returned == null ? waitingExecution(engine, instanceId) : returned.getId();
    }

    private static void requireOwningTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Document approval requires its owning transaction");
        }
    }

    private <T> T execute(Command command, java.util.function.BiFunction<RuntimeService, Invocation, T> action) {
        requireOwningTransaction();
        if (active.get() != null) throw rejected();
        var engine = runtime.getIfAvailable();
        if (engine == null) throw rejected();
        String tenant = Objects.toString(command.tenantId(), null);
        var invocation = new Invocation(command, tenant, businessKey(tenant, command.documentId()));
        var identities = identity.getObject();
        var previous = identities.getCurrentAuthentication();
        active.set(invocation);
        try {
            identities.setAuthentication(Long.toString(command.actorId()), List.of(),
                    tenant == null ? List.of() : List.of(tenant));
            return action.apply(engine, invocation);
        } finally {
            active.remove();
            if (previous == null) identities.clearAuthentication();
            else identities.setAuthentication(previous);
        }
    }

    private String configuredReviewer(Command command) {
        String property = command.tenantId() == null
                ? "tiny.export.demo.approval.platform-reviewer-id"
                : "tiny.export.demo.approval.tenant-reviewers." + command.tenantId();
        Long reviewer = settings.getProperty(property, Long.class);
        if (reviewer == null || reviewer <= 0 || reviewer == command.actorId()) {
            throw new AccessDeniedException("An independent document approval assignee must be configured for this scope");
        }
        return reviewer.toString();
    }

    private Optional<ProcessDefinition> findDefinition(String tenant) {
        var models = repository.getIfAvailable();
        if (models == null) return Optional.empty();
        var query = models.createProcessDefinitionQuery().processDefinitionKey(KEY).active();
        if (tenant == null) query.withoutTenantId();
        else query.tenantIdIn(tenant);
        return query.orderByProcessDefinitionVersion().desc().listPage(0, 1).stream().findFirst();
    }

    private ProcessDefinition definition(String tenant) {
        var definition = findDefinition(tenant)
                .orElseThrow(() -> new AccessDeniedException("No active document approval model for the current scope"));
        verifyDefinition(definition, tenant);
        return definition;
    }

    @Override
    public java.util.Optional<RoleAssignmentEffects.WorkflowCandidate> platformRole(long roleId) {
        Long configured = settings.getProperty("tiny.export.demo.approval.platform-candidate-role-id", Long.class);
        if (configured == null || configured != roleId || repository.getIfAvailable() == null) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new RoleAssignmentEffects.WorkflowCandidate(roleId, KEY, definition(null).getId()));
        } catch (AccessDeniedException unavailable) {
            return java.util.Optional.empty();
        }
    }

    @Override
    public String processKey() {
        return KEY;
    }

    @Override
    public boolean verifiesDefinition(String definitionId, String engineTenant) {
        try {
            verifyDefinition(repository.getObject().getProcessDefinition(definitionId), engineTenant);
            return true;
        } catch (AccessDeniedException denied) {
            return false;
        }
    }

    private boolean verifyDefinition(ProcessDefinition definition, String tenant) {
        if (definition == null || !KEY.equals(definition.getKey()) || !Objects.equals(tenant, definition.getTenantId())) {
            throw rejected();
        }
        try (var deployed = repository.getObject().getResourceAsStream(definition.getDeploymentId(), definition.getResourceName());
             var canonical = new ClassPathResource(RESOURCE).getInputStream();
             var reviewed = new ClassPathResource(REVIEWED_RESOURCE).getInputStream();
             var corrected = new ClassPathResource(RETURN_WITHDRAW_RESOURCE).getInputStream();
             var legacy = new ClassPathResource(LEGACY_RESOURCE).getInputStream()) {
            byte[] model = deployed.readAllBytes();
            if (Arrays.equals(model, canonical.readAllBytes()) || Arrays.equals(model, reviewed.readAllBytes())) return true;
            if (Arrays.equals(model, legacy.readAllBytes())) return false;
            byte[] approvedCorrection = corrected.readAllBytes();
            if (Arrays.equals(model, approvedCorrection)) return true;
            String normalized = new com.tiny.platform.workflow.core.BpmnValidationHelper()
                    .fixBpmnValidationErrors(new String(approvedCorrection, StandardCharsets.UTF_8));
            if (Arrays.equals(model, normalized.getBytes(StandardCharsets.UTF_8))) return true;
            throw rejected();
        } catch (IOException failure) {
            throw new IllegalStateException("Document approval model cannot be verified", failure);
        }
    }

    private Task reviewTask(String instance, String tenant) {
        var task = tasks.getObject().createTaskQuery().processInstanceId(instance).taskDefinitionKey(REVIEW).singleResult();
        if (task == null || !Objects.equals(tenant, task.getTenantId())) throw rejected();
        return task;
    }

    @Override
    public void notify(DelegateExecution execution) {
        if (active.get() == null) {
            var task = requireReview(execution, AuthorizedWorkflowTask.Operation.COMPLETE);
            var decision = reviewDecision(task);
            String activity = decision == Transition.APPROVE ? "approved" : "returned";
            if (!activity.equals(execution.getCurrentActivityId())) throw rejected();
            documents.getObject().applyWorkflowDecision(task.tenant(), documentId(task,execution), task.actor(),
                    task.instanceId(),decision,reviewReason(task,decision));
            return;
        }
        var invocation = requireInvocation(execution);
        String activity = execution.getCurrentActivityId();
        var transition = invocation.command.transition();
        if ("opened".equals(activity) || "submitted".equals(activity)) {
            if (invocation.started || invocation.command.instanceId() != null
                    || transition != Transition.SUBMIT && transition != Transition.OPEN_DOCUMENT) throw rejected();
            invocation.started = true;
            return;
        }
        if (WAITING.equals(activity)) {
            if (transition != Transition.SUBMIT && (transition != Transition.OPEN_DOCUMENT
                    || invocation.command.instanceId() == null)) throw rejected();
            return;
        }
        var outcome = switch (execution.getCurrentActivityId()) {
            case "approved" -> Status.APPROVED;
            case "returned" -> Status.RETURNED;
            case "withdrawn", "withdrawReturned" -> Status.OPEN;
            default -> throw rejected();
        };
        if ((!invocation.completedTask && !invocation.interruptingReview) || invocation.outcome != null
                || outcome != invocation.command.transition().destination()) throw rejected();
        invocation.outcome = outcome;
    }

    @Override
    public void notify(DelegateTask task) {
        if (active.get() == null) {
            var execution = task.getExecution();
            boolean assignment = TaskListener.EVENTNAME_ASSIGNMENT.equals(task.getEventName());
            var assignmentOperation = task.getOwner() == null ? AuthorizedWorkflowTask.Operation.CLAIM
                : AuthorizedWorkflowTask.Operation.ASSIGN_CANDIDATE;
            var authorization = requireReview(execution, assignment ? assignmentOperation : AuthorizedWorkflowTask.Operation.COMPLETE);
            if (!authorization.taskId().equals(task.getId())
                    || !Long.toString(authorization.actor()).equals(task.getAssignee())
                    || !REVIEW.equals(task.getTaskDefinitionKey())) throw rejected();
            if (assignment || TaskListener.EVENTNAME_COMPLETE.equals(task.getEventName())) {
                documents.getObject().requireWorkflowReviewer(authorization.tenant(),documentId(authorization,execution),
                        authorization.actor(),authorization.instanceId());
            }
            if (TaskListener.EVENTNAME_COMPLETE.equals(task.getEventName())) {
                var decision = reviewDecision(authorization);
                execution.setVariable(DECISION,decision.name());
                if (decision == Transition.RETURN) execution.setVariable("documentReturnReason",reviewReason(authorization,decision));
            }
            return;
        }
        var invocation = requireInvocation(task.getExecution());
        if (TaskListener.EVENTNAME_CREATE.equals(task.getEventName())) {
            if (invocation.command.transition() != Transition.SUBMIT || !REVIEW.equals(task.getTaskDefinitionKey())) throw rejected();
            return;
        }
        if (!Objects.equals(invocation.taskId, task.getId())) throw rejected();
        if (TaskListener.EVENTNAME_ASSIGNMENT.equals(task.getEventName())) {
            if (invocation.reviewer == null || !invocation.reviewer.equals(task.getAssignee())
                    || invocation.command.transition() != Transition.SUBMIT) throw rejected();
        } else if (TaskListener.EVENTNAME_COMPLETE.equals(task.getEventName())) {
            if (!Transition.WITHDRAW.name().equals(task.getVariable(DECISION))) throw rejected();
            invocation.completedTask = true;
        } else if (!invocation.completedTask && !(invocation.interruptingReview
                && TaskListener.EVENTNAME_DELETE.equals(task.getEventName()))) {
            throw rejected();
        }
    }

    private AuthorizedWorkflowTask.Decision requireReview(DelegateExecution execution, AuthorizedWorkflowTask.Operation operation) {
        var task = AuthorizedWorkflowTask.current();
        if (task == null || task.operation() != operation || !task.instanceId().equals(execution.getProcessInstanceId())
                || !Objects.equals(execution.getTenantId(), Objects.toString(task.tenant(),null))) throw rejected();
        return task;
    }

    private static long documentId(AuthorizedWorkflowTask.Decision task, DelegateExecution execution) {
        String prefix = "demo-usage:" + Objects.toString(task.tenant(),"platform") + ":";
        String key = execution.getProcessBusinessKey();
        if (key == null || !key.startsWith(prefix)) throw rejected();
        String value = key.substring(prefix.length());
        if (!value.matches("[1-9][0-9]{0,18}")) throw rejected();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw rejected();
        }
    }

    /**
     * Publishes the reviewer decisions to the task page. The same list validates the submitted
     * result, so the rendered options and the accepted values cannot drift apart.
     */
    @Override
    public String processDefinitionKey() {
        return KEY;
    }

    @Override
    public List<String> allowedDecisions() {
        return REVIEW_DECISIONS.stream().map(Enum::name).toList();
    }

    private static Transition reviewDecision(AuthorizedWorkflowTask.Decision task) {
        if (!java.util.Set.of("result","comment").containsAll(task.variables().keySet())) {
            throw new IllegalArgumentException("Document approval accepts only result and comment");
        }
        String result = Objects.toString(task.variables().get("result"),"");
        Transition decision;
        try {
            decision = Transition.valueOf(result);
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("Document approval result must be one of " + REVIEW_DECISIONS, unknown);
        }
        if (!REVIEW_DECISIONS.contains(decision)) {
            throw new IllegalArgumentException("Document approval result must be one of " + REVIEW_DECISIONS);
        }
        return decision;
    }

    private static String reviewReason(AuthorizedWorkflowTask.Decision task, Transition decision) {
        Object comment = task.variables().get("comment");
        return decision.validateReason(comment instanceof String reason ? reason : null);
    }

    private Invocation requireInvocation(DelegateExecution execution) {
        var invocation = active.get();
        if (invocation == null || !invocation.key.equals(execution.getProcessBusinessKey())
                || !Objects.equals(invocation.tenant, execution.getTenantId())
                || invocation.command.instanceId() != null
                    && !invocation.command.instanceId().equals(execution.getProcessInstanceId())) throw rejected();
        return invocation;
    }

    private static AccessDeniedException rejected() {
        return new AccessDeniedException("Exact authorized document approval command and workflow instance required");
    }

    private static final class Invocation {
        final Command command;
        final String tenant;
        final String key;
        String taskId;
        String reviewer;
        boolean started;
        boolean completedTask;
        boolean interruptingReview;
        Status outcome;

        Invocation(Command command, String tenant, String key) {
            this.command = command;
            this.tenant = tenant;
            this.key = key;
        }
    }
}
