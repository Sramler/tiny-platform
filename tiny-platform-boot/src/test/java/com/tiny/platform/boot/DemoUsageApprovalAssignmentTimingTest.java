package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow.Command;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.TaskService;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.DelegateTask;
import org.camunda.bpm.engine.delegate.TaskListener;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Step 4: the assignment listener's reviewer checks move to create, because an engine that sees
 * camunda:assignee fires assignment right after create -- before submit() can publish taskId.
 *
 * <p>Three layers: (1) the extracted pure rule, (2) the create -> assignment listener sequence
 * driven against a real adapter, (3) a real-engine probe proving the Camunda 7 event order and
 * that the declared assignee is already visible in the create event.
 */
public class DemoUsageApprovalAssignmentTimingTest {
    private static final String INVOCATION_CLASS =
        "com.tiny.platform.boot.DemoUsageApprovalWorkflowAdapter$Invocation";
    private static final String KEY = "demo-usage:platform:85";
    private static final Command SUBMIT = new Command(null, 85, 7, null, Transition.SUBMIT, null);

    // ------------------------------------------------------------------ (1) pure rule

    @Test
    void acceptsNoDeclarationAndAMatchingDeclaration() {
        assertDoesNotThrow(() -> declare(Transition.SUBMIT, "review", "8", null, 7));
        assertDoesNotThrow(() -> declare(Transition.SUBMIT, "review", "8", "8", 7));
    }

    @Test
    void rejectsMissingExpectationBlankMismatchAndSelfReview() {
        // role-candidate mode has no expected reviewer: a declared assignee must not slip through
        assertThrows(AccessDeniedException.class, () -> declare(Transition.SUBMIT, "review", null, "8", 7));
        assertThrows(AccessDeniedException.class, () -> declare(Transition.SUBMIT, "review", "8", "", 7));
        assertThrows(AccessDeniedException.class, () -> declare(Transition.SUBMIT, "review", "8", "9", 7));
        assertThrows(AccessDeniedException.class, () -> declare(Transition.SUBMIT, "review", "7", "7", 7));
    }

    @Test
    void rejectsWrongTransitionOrWrongNode() {
        assertThrows(AccessDeniedException.class, () -> declare(Transition.WITHDRAW, "review", "8", "8", 7));
        assertThrows(AccessDeniedException.class, () -> declare(Transition.SUBMIT, "someOtherTask", "8", "8", 7));
    }

    private static void declare(Transition transition, String node, String expected, String declared, long actor) {
        DemoUsageApprovalWorkflowAdapter.verifyReviewerDeclaration(transition, node, expected, declared, actor);
    }

    // ------------------------------------------------- (2) create -> assignment sequence

    @Test
    void declaredAssigneePassesCreateThenAssignmentWithoutTaskIdRace() throws Exception {
        var adapter = adapter();
        var active = activeOf(adapter);
        Object invocation = newInvocation(SUBMIT, "8");
        active.set(invocation);
        try {
            var execution = execution();
            adapter.notify(task(execution, TaskListener.EVENTNAME_CREATE, "task-1", "review", "8"));
            assertEquals("task-1", field(invocation, "taskId"), "create must publish taskId early");
            assertDoesNotThrow(() -> adapter.notify(
                task(execution, TaskListener.EVENTNAME_ASSIGNMENT, "task-1", "review", "8")));
        } finally {
            active.remove();
        }
    }

    @Test
    void undeclaredAssigneeStillAcceptsTheLegacyPostCreationAssignment() throws Exception {
        var adapter = adapter();
        var active = activeOf(adapter);
        Object invocation = newInvocation(SUBMIT, "8");
        active.set(invocation);
        try {
            var execution = execution();
            adapter.notify(task(execution, TaskListener.EVENTNAME_CREATE, "task-1", "review", null));
            assertEquals("task-1", field(invocation, "taskId"));
            assertDoesNotThrow(() -> adapter.notify(
                task(execution, TaskListener.EVENTNAME_ASSIGNMENT, "task-1", "review", "8")));
        } finally {
            active.remove();
        }
    }

    @Test
    void createRejectsAMismatchedDeclarationAndDoesNotPublishTaskId() throws Exception {
        var adapter = adapter();
        var active = activeOf(adapter);
        Object invocation = newInvocation(SUBMIT, "8");
        active.set(invocation);
        try {
            assertThrows(AccessDeniedException.class, () -> adapter.notify(
                task(execution(), TaskListener.EVENTNAME_CREATE, "task-1", "review", "9")));
            assertNull(field(invocation, "taskId"));
        } finally {
            active.remove();
        }
    }

    @Test
    void roleModeWithADeclaredAssigneeIsRejected() throws Exception {
        var adapter = adapter();
        var active = activeOf(adapter);
        Object invocation = newInvocation(SUBMIT, null); // role mode: no configured reviewer
        active.set(invocation);
        try {
            assertThrows(AccessDeniedException.class, () -> adapter.notify(
                task(execution(), TaskListener.EVENTNAME_CREATE, "task-1", "review", "8")));
        } finally {
            active.remove();
        }
    }

    @Test
    void createCanOnlyHappenOnceAndAnEarlyAssignmentIsStillDenied() throws Exception {
        var adapter = adapter();
        var active = activeOf(adapter);
        Object invocation = newInvocation(SUBMIT, "8");
        active.set(invocation);
        try {
            var execution = execution();
            // An assignment arriving before create must still be rejected (no widening).
            assertThrows(AccessDeniedException.class, () -> adapter.notify(
                task(execution, TaskListener.EVENTNAME_ASSIGNMENT, "task-1", "review", "8")));
            adapter.notify(task(execution, TaskListener.EVENTNAME_CREATE, "task-1", "review", "8"));
            assertThrows(AccessDeniedException.class, () -> adapter.notify(
                task(execution, TaskListener.EVENTNAME_CREATE, "task-1", "review", "8")));
        } finally {
            active.remove();
        }
    }

    // ------------------------------------------------------ (3) real-engine event probe

    @Test
    void engineFiresAssignmentAfterCreateWithAssigneeAlreadySet() {
        var source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var manager = new DataSourceTransactionManager(source);
        var probe = new Probe();
        var configuration = new SpringTransactionsProcessEngineConfiguration();
        configuration.setProcessEngineName("assignee-probe-" + UUID.randomUUID());
        configuration.setDataSource(source);
        configuration.setTransactionManager(manager);
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setHistory("full");
        configuration.setJobExecutorActivate(false);
        configuration.setMetricsEnabled(false);
        configuration.setDbMetricsReporterActivate(false);
        configuration.setBeans(Map.of("probe", probe));
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment().addString("probe.bpmn", PROBE_BPMN).deploy();
            new TransactionTemplate(manager).execute(status ->
                engine.getRuntimeService().startProcessInstanceByKey("assigneeProbe"));
            assertEquals(List.of("create=8", "assignment=8"), probe.events,
                "camunda:assignee must be visible in create and fire assignment right after it");
        } finally {
            engine.close();
        }
    }

    private static final String PROBE_BPMN = """
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                     targetNamespace="https://tiny-platform.local/probe">
          <process id="assigneeProbe" isExecutable="true" camunda:historyTimeToLive="30">
            <startEvent id="start"/>
            <sequenceFlow id="toReview" sourceRef="start" targetRef="review"/>
            <userTask id="review" name="review" camunda:assignee="8">
              <extensionElements>
                <camunda:taskListener delegateExpression="${probe}" event="create"/>
                <camunda:taskListener delegateExpression="${probe}" event="assignment"/>
              </extensionElements>
            </userTask>
            <sequenceFlow id="toEnd" sourceRef="review" targetRef="end"/>
            <endEvent id="end"/>
          </process>
        </definitions>
        """;

    /** Records (event, assignee) for every task listener invocation, in engine order. */
    public static final class Probe implements TaskListener {
        final List<String> events = new ArrayList<>();
        @Override public void notify(DelegateTask task) {
            events.add(task.getEventName() + "=" + task.getAssignee());
        }
    }

    // ------------------------------------------------------------------ test helpers

    private static DemoUsageApprovalWorkflowAdapter adapter() {
        var beans = new StaticListableBeanFactory();
        // Step 6 removed the Environment/settings constructor parameter: the approver is
        // declared by the deployed model, not by JVM properties.
        return new DemoUsageApprovalWorkflowAdapter(
            beans.getBeanProvider(RuntimeService.class),
            beans.getBeanProvider(HistoryService.class),
            beans.getBeanProvider(TaskService.class),
            beans.getBeanProvider(RepositoryService.class),
            beans.getBeanProvider(IdentityService.class),
            beans.getBeanProvider(DemoUsageApprovalWriteback.class));
    }

    private static DelegateExecution execution() {
        var execution = mock(DelegateExecution.class);
        when(execution.getProcessBusinessKey()).thenReturn(KEY);
        when(execution.getTenantId()).thenReturn(null);
        when(execution.getProcessInstanceId()).thenReturn("instance-1");
        return execution;
    }

    private static DelegateTask task(DelegateExecution execution, String event,
                                     String id, String definitionKey, String assignee) {
        var task = mock(DelegateTask.class);
        when(task.getExecution()).thenReturn(execution);
        when(task.getEventName()).thenReturn(event);
        when(task.getId()).thenReturn(id);
        when(task.getTaskDefinitionKey()).thenReturn(definitionKey);
        when(task.getAssignee()).thenReturn(assignee);
        return task;
    }

    /** Test seam: drive notify() with an active invocation without booting a full document flow. */
    private static Object newInvocation(Command command, String reviewer) throws Exception {
        Class<?> type = Class.forName(INVOCATION_CLASS);
        Constructor<?> ctor = type.getDeclaredConstructor(Command.class, String.class, String.class);
        ctor.setAccessible(true);
        Object invocation = ctor.newInstance(command, null, KEY);
        if (reviewer != null) setField(invocation, "reviewer", reviewer);
        return invocation;
    }

    @SuppressWarnings("unchecked")
    private static ThreadLocal<Object> activeOf(DemoUsageApprovalWorkflowAdapter adapter) throws Exception {
        Field field = DemoUsageApprovalWorkflowAdapter.class.getDeclaredField("active");
        field.setAccessible(true);
        return (ThreadLocal<Object>) field.get(adapter);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
