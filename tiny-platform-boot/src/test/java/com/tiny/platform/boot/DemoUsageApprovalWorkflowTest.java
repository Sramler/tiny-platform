package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow.Command;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import java.util.Map;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.workflow.camunda7.pbac.AuthorizedWorkflowTask;
import com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskProofFixture;
import org.springframework.transaction.TransactionDefinition;
import static org.mockito.Mockito.*;
import java.util.UUID;
import javax.sql.DataSource;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.TaskService;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

public class DemoUsageApprovalWorkflowTest {
    /** Pre-step-6 v2 byte snapshot: structurally non-compliant, used as a negative sample. */
    private static final String PREVIOUS = "processes/demo-usage-approval-v2.xml";
    private static final String LEGACY = "processes/demo-usage-approval-legacy.xml";
    private static final String REVIEWED = "processes/demo-usage-approval-reviewed.xml";
    private static final String RETURN_WITHDRAW = "processes/demo-usage-approval-return-withdraw.xml";

    @Test
    void returnedDocumentCanWithdrawToOpenAndSubmitAgainInTheSameInstance() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new EngineFixture(source, null, documents)) {
            // Step 6: every trusted definition must declare its approver on the model.
            String declared = new String(EngineFixture.v4Baseline("camunda:assignee=\"8\""),
                    java.nio.charset.StandardCharsets.UTF_8);
            fixture.engine.getRepositoryService().createDeployment().addString("return-withdraw.bpmn", declared).deploy();
            var opened = fixture.transaction.execute(status -> fixture.workflow.open(null, 85, 7).orElseThrow());
            String instance = opened.instanceId();
            assertFalse(fixture.workflow.canWithdrawReturned(null, 85, instance));
            fixture.advance(new Command(null, 85, 7, instance, Transition.SUBMIT, null));
            fixture.complete(instance, 8, "RETURN", "请修改");
            assertTrue(fixture.workflow.canWithdrawReturned(null, 85, instance));
            assertFalse(fixture.workflow.canWithdrawReturned(null, 86, instance));
            var runtime = fixture.engine.getRuntimeService();
            String subscription = runtime.createExecutionQuery().processInstanceId(instance)
                    .messageEventSubscriptionName("demo_usage_document_withdraw_returned").singleResult().getId();
            assertThrows(RuntimeException.class, () -> runtime.messageEventReceived("demo_usage_document_withdraw_returned", subscription));
            var withdrawn = fixture.advance(new Command(null, 85, 7, instance, Transition.WITHDRAW, null));
            assertEquals(Status.OPEN, withdrawn.status());
            assertEquals(instance, withdrawn.instanceId());
            assertFalse(fixture.workflow.canWithdrawReturned(null, 85, instance));
            assertNotNull(runtime.createExecutionQuery().processInstanceId(instance).activityId("awaitSubmission").singleResult());
            fixture.advance(new Command(null, 85, 7, instance, Transition.SUBMIT, null));
            fixture.complete(instance, 8, "APPROVE", "通过");
            verify(documents).applyWorkflowDecision(null, 85, 8, instance, Transition.APPROVE, "通过");
        }
    }

    @Test
    void nonCompliantDeploymentsNeverShadowTheTrustedV4Definition() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new EngineFixture(source, null, documents)) {
            var engine = fixture.engine;
            // Two structurally non-compliant definitions get higher version numbers.
            engine.getRepositoryService().createDeployment().addClasspathResource(PREVIOUS).deploy();
            engine.getRepositoryService().createDeployment().addInputStream("reviewed.bpmn",
                DemoUsageApprovalWorkflowTest.class.getClassLoader().getResourceAsStream(REVIEWED)).deploy();

            var opened = fixture.transaction.execute(status -> fixture.workflow.open(null, 84, 7).orElseThrow());
            String instance = opened.instanceId();
            assertEquals(Status.OPEN, opened.status());
            // Step 5: findDefinition() skips non-compliant versions, so the bound definition is
            // still the trusted v4 baseline (version 1), not the newer version 3.
            assertEquals(1, fixture.workflow.diagram(null, 84, instance).orElseThrow().version());
            assertEquals(Status.PENDING_REVIEW, fixture.advance(new Command(null, 84, 7, instance, Transition.SUBMIT, null)).status());
            assertEquals(Status.OPEN, fixture.advance(new Command(null, 84, 7, instance, Transition.WITHDRAW, null)).status());
            fixture.advance(new Command(null, 84, 7, instance, Transition.SUBMIT, null));
            fixture.complete(instance, 8, "RETURN", "请修改");
            assertNotNull(engine.getRuntimeService().createExecutionQuery()
                .processInstanceId(instance).activityId("awaitResubmission").singleResult());
            assertEquals(instance, fixture.advance(new Command(null, 84, 7, instance, Transition.SUBMIT, null)).instanceId());
            fixture.complete(instance, 8, "APPROVE", "通过");
            verify(documents).applyWorkflowDecision(null, 84, 8, instance, Transition.APPROVE, "通过");
            assertEquals(0, engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count());
        }
    }

    @Test
    void realEngineReusesOneV4InstanceAcrossRoundsAndRollsBackAFailedWriteback() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new EngineFixture(source, null,documents)) {
            var tasks = fixture.engine.getTaskService();
            var runtime = fixture.engine.getRuntimeService();
            var first = fixture.advance(new Command(null, 80, 7, null, Transition.SUBMIT, null));
            assertEquals(Status.PENDING_REVIEW, first.status());
            var original = fixture.workflow.diagram(null, 80, first.instanceId()).orElseThrow();
            assertTrue(original.bpmnXml().contains("approvedFlow"));
            assertTrue(fixture.workflow.diagram(null, 81, first.instanceId()).isEmpty());
            assertTrue(fixture.workflow.diagram(1L, 80, first.instanceId()).isEmpty());
            var review = tasks.createTaskQuery().processInstanceId(first.instanceId()).singleResult();
            assertEquals("8",review.getAssignee());
            String taskId = review.getId();
            assertThrows(RuntimeException.class, () -> fixture.complete(first.instanceId(),7,"APPROVE",null));
            assertThrows(RuntimeException.class, () -> fixture.advance(new Command(null, 81, 8, null, Transition.SUBMIT, null)));
            assertThrows(RuntimeException.class, () -> fixture.claim(first.instanceId(),9));
            assertThrows(RuntimeException.class, () -> tasks.complete(taskId, Map.of("documentDecision", "APPROVE")));
            assertThrows(RuntimeException.class, () -> runtime.deleteProcessInstance(first.instanceId(), "external"));
            assertThrows(RuntimeException.class, () -> fixture.advance(new Command(null, 81, 8, first.instanceId(), Transition.APPROVE, null)));
            assertEquals(1, tasks.createTaskQuery().taskId(taskId).count());

            doThrow(new IllegalStateException("writeback failed")).when(documents)
                    .applyWorkflowDecision(null,80,8,first.instanceId(),Transition.APPROVE,null);
            assertThrows(RuntimeException.class, () -> fixture.complete(first.instanceId(),8,"APPROVE",null));
            assertEquals(1, tasks.createTaskQuery().taskId(taskId).count());
            fixture.complete(first.instanceId(),8,"RETURN","核对数量");
            verify(documents).applyWorkflowDecision(null,80,8,first.instanceId(),Transition.RETURN,"核对数量");
            assertEquals(0, tasks.createTaskQuery().taskId(taskId).count());
            assertEquals(original, fixture.workflow.diagram(null, 80, first.instanceId()).orElseThrow());

            // v4 keeps one instance alive across withdrawal / return / resubmission rounds.
            var second = fixture.advance(new Command(null, 80, 7, first.instanceId(), Transition.SUBMIT, null));
            assertEquals(first.instanceId(), second.instanceId());
            assertEquals(Status.OPEN, fixture.advance(new Command(null, 80, 7, first.instanceId(), Transition.WITHDRAW, null)).status());

            var third = fixture.advance(new Command(null, 80, 7, first.instanceId(), Transition.SUBMIT, null));
            assertEquals(first.instanceId(), third.instanceId());
            fixture.complete(first.instanceId(),8,"APPROVE","用量核对通过");
            verify(documents).applyWorkflowDecision(null,80,8,first.instanceId(),Transition.APPROVE,"用量核对通过");
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(first.instanceId()).count());
            assertTrue(fixture.engine.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(first.instanceId()).list().stream()
                    .allMatch(task -> "8".equals(task.getAssignee())));
        }
    }

    @Test
    void sharedRoleTaskKeepsItsSubmitterAndCanOnlyBeAssignedInsideCandidateCompletion() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        // Step 6: role mode is declared by the model (candidateGroups), not by a JVM property.
        try (var fixture = new EngineFixture(source, null, documents,
                "camunda:candidateGroups=\"platform-role:44\"")) {
            var pending = fixture.advance(new Command(null, 81, 7, null, Transition.SUBMIT, null, "角色候选审批验收单"));
            var tasks = fixture.engine.getTaskService();
            var task = tasks.createTaskQuery().processInstanceId(pending.instanceId()).singleResult();
            assertNull(task.getAssignee());
            assertEquals("角色候选审批验收单", task.getName());
            assertEquals("7", task.getOwner());
            assertTrue(tasks.getIdentityLinksForTask(task.getId()).stream()
                .anyMatch(link -> "candidate".equals(link.getType()) && "platform-role:44".equals(link.getGroupId())));
            assertThrows(RuntimeException.class, () -> fixture.claim(pending.instanceId(), 8));
            fixture.transaction.executeWithoutResult(status -> {
                WorkflowTaskProofFixture.execute(new AuthorizedWorkflowTask.Decision(
                    AuthorizedWorkflowTask.Operation.ASSIGN_CANDIDATE, 8, null, task.getId(), pending.instanceId(), Map.of()),
                    () -> tasks.claim(task.getId(), "8"));
                WorkflowTaskProofFixture.execute(new AuthorizedWorkflowTask.Decision(
                    AuthorizedWorkflowTask.Operation.COMPLETE, 8, null, task.getId(), pending.instanceId(), Map.of("result", "APPROVE")),
                    () -> tasks.complete(task.getId(), Map.of("result", "APPROVE")));
            });
            assertEquals(0, tasks.createTaskQuery().taskId(task.getId()).count());
            assertThrows(RuntimeException.class, () -> fixture.complete(pending.instanceId(), 9, "APPROVE", null));
            verify(documents).applyWorkflowDecision(null, 81, 8, pending.instanceId(), Transition.APPROVE, null);
        }
    }

    @Test
    void v4LifecycleWaitsForSubmissionAndReusesOneInstanceUntilApproved() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new EngineFixture(source, null, documents)) {
            var engine = fixture.engine;
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            var open = fixture.transaction.execute(status -> fixture.workflow.open(null, 80, 7).orElseThrow());
            String id = open.instanceId();
            assertEquals(Status.OPEN, open.status());
            assertEquals(0, tasks.createTaskQuery().processInstanceId(id).count());
            var idle = runtime.createExecutionQuery().processInstanceId(id).activityId("awaitSubmission").singleResult();
            assertThrows(RuntimeException.class, () -> runtime.signal(idle.getId(), Map.of("documentDiscard", false)));
            assertThrows(RuntimeException.class, () -> fixture.advance(new Command(null, 81, 7, id, Transition.SUBMIT, null)));
            assertThrows(RuntimeException.class, () -> fixture.advance(new Command(42L, 80, 7, id, Transition.SUBMIT, null)));

            assertEquals(id, fixture.advance(new Command(null, 80, 7, id, Transition.SUBMIT, null)).instanceId());
            String firstTask = tasks.createTaskQuery().processInstanceId(id).singleResult().getId();
            assertEquals(id, fixture.advance(new Command(null, 80, 7, id, Transition.WITHDRAW, null)).instanceId());
            assertEquals(0, tasks.createTaskQuery().processInstanceId(id).count());
            assertNotNull(runtime.createExecutionQuery().processInstanceId(id).activityId("awaitSubmission").singleResult());

            assertEquals(id, fixture.advance(new Command(null, 80, 7, id, Transition.SUBMIT, null)).instanceId());
            String secondTask = tasks.createTaskQuery().processInstanceId(id).singleResult().getId();
            assertNotEquals(firstTask, secondTask);
            fixture.complete(id, 8, "RETURN", "请修改");
            verify(documents).applyWorkflowDecision(null, 80, 8, id, Transition.RETURN, "请修改");
            assertNotNull(runtime.createExecutionQuery().processInstanceId(id).activityId("awaitResubmission").singleResult());

            assertEquals(id, fixture.advance(new Command(null, 80, 7, id, Transition.SUBMIT, null)).instanceId());
            assertNotEquals(secondTask, tasks.createTaskQuery().processInstanceId(id).singleResult().getId());
            fixture.complete(id, 8, "APPROVE", "通过");
            verify(documents).applyWorkflowDecision(null, 80, 8, id, Transition.APPROVE, "通过");
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
            assertTrue(fixture.workflow.diagram(null, 80, id).orElseThrow().bpmnXml().contains("DocumentLifecycleDiagram"));
        }
    }

    @Test
    void logicalDeletionEndsTheInstanceOnceTheDraftDecisionExitIsRestored() throws Exception {
        // Step 6 restored draftDecision/discardFlow on the canonical model, so documentDiscard=true
        // reaches the discarded endEvent instead of silently advancing the instance to review.
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new EngineFixture(source, null, documents)) {
            try (var in = getClass().getClassLoader().getResourceAsStream("processes/demo-usage-approval.bpmn")) {
                assertNotNull(in);
                String normalized = new com.tiny.platform.workflow.core.BpmnValidationHelper()
                        .fixBpmnValidationErrors(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                fixture.engine.getRepositoryService().createDeployment()
                        .addInputStream("discard.bpmn", new java.io.ByteArrayInputStream(
                                normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8))).deploy();
            }
            var open = fixture.transaction.execute(status -> fixture.workflow.open(null, 82, 7).orElseThrow());
            fixture.transaction.executeWithoutResult(
                    status -> fixture.workflow.discard(null, 82, 7, open.instanceId()));
            assertEquals(0, fixture.engine.getRuntimeService().createProcessInstanceQuery()
                    .processInstanceId(open.instanceId()).count());
        }
    }

    public static final class EngineFixture implements AutoCloseable {
        final ProcessEngine engine;
        public final DemoUsageApprovalWorkflowAdapter workflow;
        final TransactionTemplate transaction;

        private final Long tenant;
        /** Default: the deployed model declares reviewer 8 on the review node (camunda:assignee). */
        public EngineFixture(DataSource source, String tenant, DemoUsageApprovalWriteback documents) {
            this(source, tenant, documents, "camunda:assignee=\"8\"");
        }

        /** @param reviewerDeclaration camunda attribute(s) injected into the review userTask. */
        private EngineFixture(DataSource source, String tenant, DemoUsageApprovalWriteback documents,
                              String reviewerDeclaration) {
            this.tenant=tenant == null ? null : Long.valueOf(tenant);
            var manager = new DataSourceTransactionManager(source);
            transaction = new TransactionTemplate(manager);
            transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var services = new StaticListableBeanFactory();
            // Step 5: the lifecycle trust root is structural, so tests must publish the v4
            // skeleton declaration as well as deploy a compliant model.
            // Step 6: the Environment/settings parameter is gone; the approver comes from the model.
            workflow = new DemoUsageApprovalWorkflowAdapter(services.getBeanProvider(RuntimeService.class),
                    services.getBeanProvider(org.camunda.bpm.engine.HistoryService.class),
                    services.getBeanProvider(TaskService.class), services.getBeanProvider(RepositoryService.class),
                    services.getBeanProvider(IdentityService.class),services.getBeanProvider(DemoUsageApprovalWriteback.class),
                    new com.tiny.platform.workflow.api.WorkflowModelInvariantResolver(
                        java.util.List.of(new DemoUsageApprovalModelInvariants())));
            services.addBean("documents",documents);
            var configuration = new SpringTransactionsProcessEngineConfiguration();
            configuration.setProcessEngineName("document-approval-" + UUID.randomUUID());
            configuration.setDataSource(source);
            configuration.setTransactionManager(manager);
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setHistory("full");
            configuration.setJobExecutorActivate(false);
            configuration.setMetricsEnabled(false);
            configuration.setDbMetricsReporterActivate(false);
            configuration.setBeans(Map.of("demoUsageApprovalWorkflow", workflow));
            engine = configuration.buildProcessEngine();
            services.addBean("runtime", engine.getRuntimeService());
            services.addBean("history", engine.getHistoryService());
            services.addBean("tasks", engine.getTaskService());
            services.addBean("repository", engine.getRepositoryService());
            services.addBean("identity", engine.getIdentityService());
            var deployment = engine.getRepositoryService().createDeployment()
                    .addInputStream("v4.bpmn", new java.io.ByteArrayInputStream(v4Baseline(reviewerDeclaration)));
            if (tenant != null) deployment.tenantId(tenant);
            deployment.deploy();
        }

        /** Normalized v4 model with the step-6 approver declaration injected on the review node. */
        private static byte[] v4Baseline(String reviewerDeclaration) {
            try (var in = DemoUsageApprovalWorkflowTest.class.getClassLoader().getResourceAsStream(RETURN_WITHDRAW)) {
                String xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replace(
                    "id=\"review\" implementation=\"##unspecified\"",
                    "id=\"review\" implementation=\"##unspecified\" " + reviewerDeclaration);
                if (!xml.contains(reviewerDeclaration)) {
                    throw new IllegalStateException("step-6 approver declaration was not injected into review");
                }
                String normalized = new com.tiny.platform.workflow.core.BpmnValidationHelper()
                        .fixBpmnValidationErrors(xml);
                return normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("v4 baseline model cannot be read", failure);
            }
        }

        public void claim(String instance, long actor) {
            transaction.executeWithoutResult(status -> {
                var tasks = engine.getTaskService();
                var task = tasks.createTaskQuery().processInstanceId(instance).singleResult();
                WorkflowTaskProofFixture.execute(new AuthorizedWorkflowTask.Decision(AuthorizedWorkflowTask.Operation.CLAIM,
                        actor,tenant,task.getId(),instance,Map.of()), () -> tasks.claim(task.getId(),Long.toString(actor)));
            });
        }

        public void complete(String instance, long actor, String result, String comment) {
            transaction.executeWithoutResult(status -> {
                var tasks = engine.getTaskService();
                var task = tasks.createTaskQuery().processInstanceId(instance).taskAssignee(Long.toString(actor)).singleResult();
                if (task == null) throw new org.springframework.security.access.AccessDeniedException("Active assigned task required");
                var variables = comment == null ? Map.of("result",(Object)result) : Map.of("result",(Object)result,"comment",comment);
                WorkflowTaskProofFixture.execute(new AuthorizedWorkflowTask.Decision(AuthorizedWorkflowTask.Operation.COMPLETE,
                        actor,tenant,task.getId(),instance,variables), () -> tasks.complete(task.getId(),variables));
            });
        }

        private DemoUsageApprovalWorkflowAdapter.Result advance(Command command) {
            return transaction.execute(status -> workflow.advance(command));
        }

        @Override
        public void close() {
            engine.close();
        }
    }
}
