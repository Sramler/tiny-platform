package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow.Command;
import com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWriteback;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Step 5: with the byte whitelist gone, a structurally compliant model whose bytes differ from
 * every historical deployment is trusted at runtime. This lets the properties panel declare the
 * reviewer as {@code camunda:assignee} on the review node and actually drive the approval chain.
 */
class DemoUsageApprovalModelDeclaredAssigneeTest {
    private static final String V4 = "processes/demo-usage-approval-return-withdraw.xml";

    @Test
    void modelDeclaredAssigneeDrivesTheWholeApprovalChain() throws Exception {
        var source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new DemoUsageApprovalWorkflowTest.EngineFixture(source, null, documents)) {
            deploy(fixture, declared("8"));

            var opened = fixture.transaction.execute(status -> fixture.workflow.open(null, 90, 7).orElseThrow());
            // Version 2 is a brand-new byte sequence. It is trusted purely on the v4 skeleton,
            // which is exactly the wall the byte lock used to impose on property-panel edits.
            assertEquals(2, fixture.workflow.diagram(null, 90, opened.instanceId()).orElseThrow().version());

            var submitted = fixture.transaction.execute(status -> fixture.workflow.advance(
                new Command(null, 90, 7, opened.instanceId(), Transition.SUBMIT, null)));
            assertEquals(Status.PENDING_REVIEW, submitted.status());
            assertTrue(submitted.lifecycle());

            var task = fixture.engine.getTaskService().createTaskQuery()
                .processInstanceId(opened.instanceId()).singleResult();
            assertEquals("8", task.getAssignee(), "the model-declared reviewer must survive creation");

            fixture.complete(opened.instanceId(), 8, "APPROVE", "模型指定审批人验收");
            verify(documents).applyWorkflowDecision(null, 90, 8, opened.instanceId(),
                Transition.APPROVE, "模型指定审批人验收");
            assertEquals(0, fixture.engine.getRuntimeService().createProcessInstanceQuery()
                .processInstanceId(opened.instanceId()).count());
        }
    }

    @Test
    void modelDeclaringTheSubmitterIsRejectedDuringSubmission() throws Exception {
        var source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var documents = mock(DemoUsageApprovalWriteback.class);
        try (var fixture = new DemoUsageApprovalWorkflowTest.EngineFixture(source, null, documents)) {
            // Step 6 removed the platform-expected reviewer: the deployed model is the only
            // source. Naming the submitter (actor 7) must still hit the self-approval rule.
            deploy(fixture, declared("7"));
            var opened = fixture.transaction.execute(status -> fixture.workflow.open(null, 91, 7).orElseThrow());
            assertThrows(RuntimeException.class, () -> fixture.transaction.execute(
                status -> fixture.workflow.advance(
                    new Command(null, 91, 7, opened.instanceId(), Transition.SUBMIT, null))));
            assertEquals(0, fixture.engine.getTaskService().createTaskQuery()
                .processInstanceId(opened.instanceId()).count());
        }
    }

    private static void deploy(DemoUsageApprovalWorkflowTest.EngineFixture fixture, byte[] model) {
        fixture.engine.getRepositoryService().createDeployment()
            .addInputStream("declared.bpmn", new ByteArrayInputStream(model)).deploy();
    }

    /** v4 baseline with the review node declaring its assignee, as the properties panel writes it. */
    private static byte[] declared(String assignee) throws Exception {
        try (var in = DemoUsageApprovalModelDeclaredAssigneeTest.class.getClassLoader().getResourceAsStream(V4)) {
            assertNotNull(in, V4);
            String xml = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace(
                "id=\"review\" implementation=\"##unspecified\"",
                "id=\"review\" implementation=\"##unspecified\" camunda:assignee=\"" + assignee + "\"");
            assertTrue(xml.contains("camunda:assignee=\"" + assignee + "\""),
                "the declared assignee must be injected into the review userTask");
            String normalized = new BpmnValidationHelper().fixBpmnValidationErrors(xml);
            assertTrue(normalized.contains("camunda:assignee=\"" + assignee + "\""),
                "normalization must preserve camunda:assignee");
            return normalized.getBytes(StandardCharsets.UTF_8);
        }
    }
}
