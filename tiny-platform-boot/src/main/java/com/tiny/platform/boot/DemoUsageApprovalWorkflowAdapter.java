package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.workflow.api.WorkflowDirectAssignment;
import com.tiny.platform.workflow.api.WorkflowModelInvariantResolver;
import com.tiny.platform.workflow.api.WorkflowTaskDecisionSource;
import com.tiny.platform.workflow.camunda7.pbac.AuthorizedWorkflowTask;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** The export module authorizes the document command before entering this engine adapter. */
@Component("demoUsageApprovalWorkflow")
public final class DemoUsageApprovalWorkflowAdapter implements DemoUsageApprovalWorkflow, ExecutionListener, TaskListener, WorkflowDirectAssignment, RoleAssignmentEffects.WorkflowCandidateRoles, WorkflowTaskDecisionSource {
    private static final String KEY = "tiny_demo_usage_approval";
    private static final String REVIEW = "review";
    private static final String WAITING = "awaitSubmission";
    private static final String WAITING_AFTER_RETURN = "awaitResubmission";
    private static final String WITHDRAW_MESSAGE = "demo_usage_document_withdraw";
    private static final String RETURN_WITHDRAW_MESSAGE = "demo_usage_document_withdraw_returned";
    private static final String DECISION = "documentDecision";
    private static final String DISCARD = "documentDiscard";
    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String ROLE_GROUP_PREFIX = "platform-role:";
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
    private final WorkflowModelInvariantResolver invariantResolver;
    private final ThreadLocal<Invocation> active = new ThreadLocal<>();

    /** Test-only form: no skeleton declaration is published unless a resolver is supplied. */
    DemoUsageApprovalWorkflowAdapter(ObjectProvider<RuntimeService> runtime, ObjectProvider<HistoryService> history,
                                     ObjectProvider<TaskService> tasks,
                                     ObjectProvider<RepositoryService> repository, ObjectProvider<IdentityService> identity,
                                     ObjectProvider<DemoUsageApprovalWriteback> documents) {
        this(runtime, history, tasks, repository, identity, documents,
            new WorkflowModelInvariantResolver(List.of()));
    }

    @Autowired
    DemoUsageApprovalWorkflowAdapter(ObjectProvider<RuntimeService> runtime, ObjectProvider<HistoryService> history,
                                     ObjectProvider<TaskService> tasks,
                                     ObjectProvider<RepositoryService> repository, ObjectProvider<IdentityService> identity,
                                     ObjectProvider<DemoUsageApprovalWriteback> documents,
                                     WorkflowModelInvariantResolver invariantResolver) {
        this.runtime = runtime;
        this.history = history;
        this.tasks = tasks;
        this.repository = repository;
        this.identity = identity;
        this.documents = documents;
        this.invariantResolver = Objects.requireNonNull(invariantResolver);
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
            // The canonical model routes an OPEN instance through draftDecision; documentDiscard=true
            // takes discardFlow -> discarded, ending the instance. (v4's direct edge has no outlet,
            // so the count assertion below still rejects it — the model decides whether delete works.)
            engine.signal(waitingExecution(engine, instanceId), Map.of(DISCARD, true));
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
            if (!verifyDefinition(repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()), invocation.tenant)) {
                throw rejected();
            }
            var returned = engine.createExecutionQuery().processInstanceId(instance.getId())
                    .messageEventSubscriptionName(RETURN_WITHDRAW_MESSAGE).singleResult();
            if (returned != null) {
                invocation.interruptingReview = true;
                engine.messageEventReceived(RETURN_WITHDRAW_MESSAGE, returned.getId());
                if (invocation.outcome != Status.OPEN) throw rejected();
                waitingExecution(engine, instance.getId());
                return new Result(instance.getId(), Status.OPEN, true);
            }
            var task = reviewTask(instance.getId(), invocation.tenant);
            invocation.taskId = task.getId();
            var subscription = engine.createExecutionQuery().processInstanceId(instance.getId())
                    .messageEventSubscriptionName(WITHDRAW_MESSAGE).singleResult();
            if (subscription == null) throw rejected();
            invocation.interruptingReview = true;
            engine.messageEventReceived(WITHDRAW_MESSAGE, subscription.getId());
            if (invocation.outcome != Status.OPEN) throw rejected();
            waitingExecution(engine, instance.getId());
            return new Result(instance.getId(), Status.OPEN, true);
        });
    }

    private Result submit(RuntimeService engine, Invocation invocation) {
        var command = invocation.command;
        var model = command.instanceId() == null ? definition(invocation.tenant) : null;
        var instance = model == null ? boundInstance(engine, invocation) : start(engine, invocation, model);
        var boundModel = model == null ? repository.getObject().getProcessDefinition(instance.getProcessDefinitionId()) : model;
        if (!verifyDefinition(boundModel, invocation.tenant)) throw rejected();
        // Step 6: the deployed model is the single source of truth for the approver. No JVM
        // property or .local/dev/application.yaml anchor is read any more.
        var declaration = reviewerDeclaration(boundModel, invocation.tenant);
        if (declaration.assignee() != null) {
            // Self-approval is forbidden even when the model itself names the submitter.
            if (declaration.assignee().equals(Long.toString(command.actorId()))) throw rejected();
            invocation.reviewer = declaration.assignee();
        } else {
            invocation.role = declaration.roleId();
        }
        // Restore documentDiscard=false: the canonical model routes submission through the
        // draftDecision gateway, whose discardFlow condition must evaluate false on a normal
        // submit. The direct-edge v4 baseline simply ignores the extra variable.
        engine.signal(submissionExecution(engine, instance.getId()), Map.of(DISCARD, false));
        var task = reviewTask(instance.getId(), invocation.tenant);
        // A v4 model carries a create taskListener, which publishes taskId before the engine can
        // fire assignment for a model-declared camunda:assignee. Some older models have no create
        // listener at all, so fall back to the original post-creation publication here.
        if (invocation.taskId == null) invocation.taskId = task.getId();
        else if (!Objects.equals(invocation.taskId, task.getId())) throw rejected();
        verifyReviewerDeclaration(command.transition(), REVIEW, invocation.reviewer,
                task.getAssignee(), command.actorId());
        if (command.documentName() != null && !command.documentName().isBlank()) {
            task.setName(command.documentName());
            tasks.getObject().saveTask(task);
        }
        if (invocation.role != null) {
            // Role mode: camunda:candidateGroups already creates the engine identity link.
            // setOwner marks the submitter so PBAC's OWNER_ <> actor keeps self-approval out.
            String group = ROLE_GROUP_PREFIX + invocation.role;
            tasks.getObject().setOwner(task.getId(), Long.toString(command.actorId()));
            boolean linked = tasks.getObject().getIdentityLinksForTask(task.getId()).stream()
                    .anyMatch(link -> "candidate".equals(link.getType()) && group.equals(link.getGroupId()));
            if (!linked) tasks.getObject().addCandidateGroup(task.getId(), group);
        } else if (task.getAssignee() == null) {
            // Model declared an assignee but the engine did not apply it (older model without a
            // create listener): keep the post-creation assignment as a compatibility fallback.
            tasks.getObject().setAssignee(task.getId(), invocation.reviewer);
            if (!invocation.reviewer.equals(reviewTask(instance.getId(), invocation.tenant).getAssignee())) throw rejected();
        }
        return new Result(instance.getId(), Status.PENDING_REVIEW, true);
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

    private Optional<ProcessDefinition> findDefinition(String tenant) {
        var models = repository.getIfAvailable();
        if (models == null) return Optional.empty();
        var query = models.createProcessDefinitionQuery().processDefinitionKey(KEY).active();
        if (tenant == null) query.withoutTenantId();
        else query.tenantIdIn(tenant);
        // A deployment whose bytes do not satisfy the v4 skeleton (including an auto-deployed
        // legacy model) must never shadow the newest trusted definition. The trust root is now
        // structural, so a compliant model becomes eligible without a Java whitelist edit.
        return query.orderByProcessDefinitionVersion().desc().list().stream()
                .filter(definition -> verifiesSkeleton(models, definition, tenant, invariantResolver))
                .findFirst();
    }

    private ProcessDefinition definition(String tenant) {
        var definition = findDefinition(tenant)
                .orElseThrow(() -> new AccessDeniedException("No active trusted document approval model for the current scope"));
        if (!verifyDefinition(definition, tenant)) throw rejected();
        return definition;
    }

    @Override
    public java.util.Optional<RoleAssignmentEffects.WorkflowCandidate> platformRole(long roleId) {
        // Step 6: a role is a workflow candidate only if the currently trusted model actually
        // declares it as platform-role:<roleId> on the review task. No config anchor any more.
        var models = repository.getIfAvailable();
        if (models == null || roleId <= 0) return java.util.Optional.empty();
        try {
            var definition = findDefinition(null).orElse(null);
            if (definition == null) return java.util.Optional.empty();
            var declaration = reviewerDeclaration(definition, null);
            if (declaration.roleId() == null || declaration.roleId() != roleId) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new RoleAssignmentEffects.WorkflowCandidate(
                    roleId, KEY, definition.getId()));
        } catch (RuntimeException unavailable) {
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
            RepositoryService models = repository.getObject();
            return verifiesSkeleton(models, models.getProcessDefinition(definitionId),
                engineTenant, invariantResolver);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /**
     * Single runtime trust root, shared by PBAC direct assignment and the document lifecycle
     * (step 5 removed the byte whitelist, closing the two-predicate window). The deployed model
     * must satisfy the declared v4 skeleton. Any failure is a denial, never an exception leaking
     * into a task query or lifecycle transaction.
     */
    static boolean verifiesSkeleton(RepositoryService models, ProcessDefinition definition,
                                    String tenant, WorkflowModelInvariantResolver resolver) {
        if (definition == null || !KEY.equals(definition.getKey())
                || !Objects.equals(tenant, definition.getTenantId())) {
            return false;
        }
        // A renamed process@id must not silently fall through to "no declaration -> no errors".
        if (resolver == null || !resolver.declares(KEY)) {
            return false;
        }
        try (var deployed = models.getResourceAsStream(
                definition.getDeploymentId(), definition.getResourceName())) {
            if (deployed == null) return false;
            return resolver.validate(KEY, parseSafely(deployed.readAllBytes())).isEmpty();
        } catch (Exception failure) {
            return false;
        }
    }

    private static Document parseSafely(byte[] bytes) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        // Malformed deployment bytes are a denial, not a stack trace on stderr.
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
            @Override public void error(org.xml.sax.SAXParseException failure)
                throws org.xml.sax.SAXException { throw failure; }
            @Override public void fatalError(org.xml.sax.SAXParseException failure)
                throws org.xml.sax.SAXException { throw failure; }
        });
        try (var in = new ByteArrayInputStream(bytes)) {
            return builder.parse(in);
        }
    }

    private boolean verifyDefinition(ProcessDefinition definition, String tenant) {
        return verifiesSkeleton(repository.getObject(), definition, tenant, invariantResolver);
    }

    /**
     * Step 6: the approver is declared by the deployed model, never by JVM properties or
     * .local/dev/application.yaml. camunda:assignee (a plain numeric user id) wins; otherwise a
     * single camunda:candidateGroups = platform-role:&lt;numeric roleId&gt; selects role mode.
     * Expressions, candidateUsers and plain role codes are denied; a model with no declaration
     * is reported as undeclared so pre-step-6 deployments can fall back to the current trusted
     * definition (see {@link #reviewerDeclaration}).
     */
    record ReviewerDeclaration(String assignee, Long roleId) {
        boolean isDeclared() { return assignee != null || roleId != null; }
    }

    private static final java.util.regex.Pattern PLATFORM_ROLE_REF =
            java.util.regex.Pattern.compile(ROLE_GROUP_PREFIX + "([1-9][0-9]{0,18})");

    /**
     * Reads the approver from the definition actually bound to the instance. Definitions deployed
     * before step 6 carry no declaration; rather than physically migrating their live instances,
     * their approver is resolved from the current trusted definition (still a model, never config).
     * A fresh instance always starts on the trusted definition, so this fallback cannot be used to
     * smuggle an unvalidated model into a new document.
     */
    private ReviewerDeclaration reviewerDeclaration(ProcessDefinition boundModel, String tenant) {
        var declaration = readDeployedDeclaration(boundModel);
        if (declaration.isDeclared()) return declaration;
        var current = findDefinition(tenant)
                .filter(definition -> !definition.getId().equals(boundModel.getId()))
                .orElseThrow(DemoUsageApprovalWorkflowAdapter::rejected);
        var fallback = readDeployedDeclaration(current);
        if (!fallback.isDeclared()) throw rejected();
        return fallback;
    }

    private ReviewerDeclaration readDeployedDeclaration(ProcessDefinition definition) {
        RepositoryService models = repository.getObject();
        try (var deployed = models.getResourceAsStream(
                definition.getDeploymentId(), definition.getResourceName())) {
            if (deployed == null) throw rejected();
            return readReviewerDeclaration(parseSafely(deployed.readAllBytes()));
        } catch (AccessDeniedException denied) {
            throw denied;
        } catch (Exception failure) {
            throw rejected();
        }
    }

    static ReviewerDeclaration readReviewerDeclaration(Document bpmn) {
        Element review = null;
        NodeList tasks = bpmn.getElementsByTagNameNS("*", "userTask");
        for (int index = 0; index < tasks.getLength(); index++) {
            if (tasks.item(index) instanceof Element element && REVIEW.equals(element.getAttribute("id"))) {
                review = element;
                break;
            }
        }
        if (review == null) throw rejected();
        // humanPerformer and candidateUsers are rejected by the deployment gate; refuse them at
        // runtime too, so a hand-edited deployment cannot open an unvalidated assignment path.
        if (review.getElementsByTagNameNS("*", "humanPerformer").getLength() > 0) throw rejected();
        if (blankToNull(camundaAttribute(review, "candidateUsers")) != null) throw rejected();
        String assignee = blankToNull(camundaAttribute(review, "assignee"));
        if (assignee != null) {
            // Only a concrete numeric user id is safe: expressions (${starter}) would bypass the
            // self-review rule and the PBAC direct-assignment join.
            if (!assignee.matches("[1-9][0-9]{0,18}")) throw rejected();
            return new ReviewerDeclaration(assignee, null);
        }
        String groups = blankToNull(camundaAttribute(review, "candidateGroups"));
        if (groups == null) return new ReviewerDeclaration(null, null); // pre-step-6 definition
        java.util.List<String> tokens = new java.util.ArrayList<>();
        for (String token : groups.split("[,;]")) {
            String value = token.trim();
            if (!value.isEmpty() && !tokens.contains(value)) tokens.add(value);
        }
        if (tokens.size() != 1) throw rejected();
        java.util.regex.Matcher role = PLATFORM_ROLE_REF.matcher(tokens.get(0));
        if (!role.matches()) throw rejected();
        return new ReviewerDeclaration(null, Long.parseLong(role.group(1)));
    }

    private static String camundaAttribute(Element element, String localName) {
        String namespaced = element.getAttributeNS(CAMUNDA_NS, localName);
        if (namespaced != null && !namespaced.isBlank()) return namespaced;
        return element.getAttribute("camunda:" + localName);
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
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
        if ("opened".equals(activity)) {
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
        // v4 withdraws by interrupting the review task with a message event (delete), never by
        // completing it. The legacy "task completed -> allow outcome" arm was unreachable and
        // has been removed; only an interrupting review may reach an outcome node here.
        if (!invocation.interruptingReview || invocation.outcome != null
                || outcome != invocation.command.transition().destination()) throw rejected();
        invocation.outcome = outcome;
    }

    @Override
    public void notify(DelegateTask task) {
        if (active.get() == null) {
            var execution = task.getExecution();
            // Standard release/unclaim: clearing the assignee fires an assignment event with a
            // null assignee. It is a task-lifecycle operation, not a reviewer decision: no
            // document state, decision variable or reviewer admission may be written here.
            if (TaskListener.EVENTNAME_ASSIGNMENT.equals(task.getEventName()) && task.getAssignee() == null) {
                var release = requireReview(execution, AuthorizedWorkflowTask.Operation.RELEASE);
                if (!release.taskId().equals(task.getId()) || !REVIEW.equals(task.getTaskDefinitionKey())) throw rejected();
                return;
            }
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
            if (invocation.taskId != null) throw rejected();
            verifyReviewerDeclaration(invocation.command.transition(), task.getTaskDefinitionKey(),
                    invocation.reviewer, task.getAssignee(), invocation.command.actorId());
            // Publish early: with camunda:assignee the engine fires assignment immediately after
            // create, before submit() regains control. Both context branches then match one task id.
            invocation.taskId = task.getId();
            return;
        }
        if (!Objects.equals(invocation.taskId, task.getId())) throw rejected();
        if (TaskListener.EVENTNAME_ASSIGNMENT.equals(task.getEventName())) {
            if (invocation.reviewer == null || !invocation.reviewer.equals(task.getAssignee())
                    || invocation.command.transition() != Transition.SUBMIT) throw rejected();
        } else if (!(invocation.interruptingReview
                && TaskListener.EVENTNAME_DELETE.equals(task.getEventName()))) {
            // v4 withdraws by interrupting the review task with a message event (delete). The
            // legacy "complete with documentDecision=WITHDRAW" arm was unreachable inside an
            // adapter invocation and has been removed; every other event here is denied.
            throw rejected();
        }
    }

    /**
     * Reviewer invariant shared by the create listener and submit(). A model-declared
     * camunda:assignee must equal the platform-expected reviewer and must not be the submitter;
     * when the model declares nobody the platform still assigns after creation. Extracted as a
     * pure function so the rule is testable without booting an engine (step 4).
     */
    static void verifyReviewerDeclaration(Transition transition, String taskDefinitionKey,
                                          String expectedReviewer, String declaredAssignee, long actorId) {
        if (transition != Transition.SUBMIT || !REVIEW.equals(taskDefinitionKey)) throw rejected();
        if (declaredAssignee == null) return;
        if (expectedReviewer == null || declaredAssignee.isBlank()
                || !expectedReviewer.equals(declaredAssignee)
                || declaredAssignee.equals(Long.toString(actorId))) throw rejected();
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
        Long role;
        boolean started;
        /** Set when advance() withdraws via a message boundary event, which deletes the review task. */
        boolean interruptingReview;
        Status outcome;

        Invocation(Command command, String tenant, String key) {
            this.command = command;
            this.tenant = tenant;
            this.key = key;
        }
    }
}
