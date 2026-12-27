package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import com.tiny.platform.infrastructure.workflow.service.ProcessModelBusinessValidationService;
import com.tiny.platform.workflow.api.WorkflowModelInvariantResolver;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Pins the v4 skeleton to the deployed baseline: graphical/format noise is ignored, but every
 * literal the adapter addresses by string is load-bearing. Also proves that the declaration is
 * actually dispatched from the existing deployment validation chain.
 */
class DemoUsageApprovalModelInvariantsTest {

    private static final String V4 = "processes/demo-usage-approval-return-withdraw.xml";
    /** Pre-step-6 byte snapshot: v2 skeleton, kept so the negative sample does not drift. */
    private static final String V2 = "processes/demo-usage-approval-v2.xml";
    private final DemoUsageApprovalModelInvariants invariants = new DemoUsageApprovalModelInvariants();

    @Test void v4BaselinePasses() throws Exception {
        assertThat(invariants.validate(parse(read(V4)))).isEmpty();
    }

    @Test void normalizedV4StillPassesBecauseSkeletonIsStructuralNotBytewise() throws Exception {
        String normalized = new BpmnValidationHelper().fixBpmnValidationErrors(read(V4));

        assertThat(normalized).isNotEqualTo(read(V4));
        assertThat(invariants.validate(parse(normalized))).isEmpty();
    }

    @Test void olderV2ModelIsNotTheBaseline() throws Exception {
        // v2 has no awaitResubmission / withdrawReturned; the skeleton is declared against v4 only.
        assertThat(invariants.validate(parse(read(V2)))).isNotEmpty();
    }

    @Test void upgradedCanonicalModelPassesTheSkeleton() throws Exception {
        // Step 6 upgraded the canonical resource to the v4 skeleton and restored discardFlow.
        assertThat(invariants.validate(parse(read("processes/demo-usage-approval.bpmn")))).isEmpty();
    }

    @Test void canonicalSeedTemplatePassesGovernedRailValidation() throws Exception {
        // P3 seed strategy: on an empty database the classpath template is deployed through the
        // governed rail (POST /process/models -> /validate -> /deploy). Pin that the unchanged
        // resource passes both checks that deployAuthorized() runs before touching the engine.
        String seed = read("processes/demo-usage-approval.bpmn");
        var service = new ProcessModelBusinessValidationService(mock(RoleRepository.class),
            new WorkflowModelInvariantResolver(List.of(invariants)));

        assertThat(new BpmnValidationHelper().validateBpmnXml(seed).isValid())
            .as("seed template must pass BPMN structure validation").isTrue();
        assertThat(service.validate(seed, ProcessModelScopeType.PLATFORM, null).errors())
            .as("seed template must pass business/skeleton validation").isEmpty();
    }

    @Test void missingNodeIsRejected() throws Exception {
        String tampered = read(V4).replace("id=\"awaitResubmission\"", "id=\"awaitResubmissionX\"");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("缺少节点 awaitResubmission"));
    }

    @Test void thirdDecisionBranchIsRejected() throws Exception {
        String extra = "<sequenceFlow id=\"extraFlow\" sourceRef=\"decision\" targetRef=\"approved\">"
            + "<conditionExpression xsi:type=\"tFormalExpression\">${documentDecision == 'WITHDRAW'}</conditionExpression>"
            + "</sequenceFlow>";
        String tampered = read(V4).replace("</process>", extra + "</process>");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("APPROVE / RETURN"));
    }

    @Test void renamedMessageIsRejected() throws Exception {
        String tampered = read(V4).replace("name=\"demo_usage_document_withdraw_returned\"",
            "name=\"changed\"");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("缺少 message demo_usage_document_withdraw_returned"));
    }

    @Test void missingReviewListenerIsRejected() throws Exception {
        String tampered = read(V4).replace(
            "<camunda:taskListener delegateExpression=\"${demoUsageApprovalWorkflow}\" event=\"delete\"/>", "");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("节点 review 缺少监听器 task:delete"));
    }

    @Test void movedBoundaryIsRejected() throws Exception {
        String tampered = read(V4).replace("attachedToRef=\"awaitResubmission\"",
            "attachedToRef=\"review\"");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("withdrawReturned 必须 attachedToRef=awaitResubmission"));
    }

    @Test void brokenListenerBeanIsRejected() throws Exception {
        String tampered = read(V4).replace("${demoUsageApprovalWorkflow}", "${otherBean}");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("监听器未指向"));
    }

    @Test void removedEdgeIsRejected() throws Exception {
        String tampered = read(V4).replace(
            "<sequenceFlow id=\"withdrawReturnedFlow\" name=\"回到开立\" sourceRef=\"withdrawReturned\" targetRef=\"awaitSubmission\"/>", "");

        assertThat(invariants.validate(parse(tampered)))
            .anyMatch(error -> error.contains("缺少连线 withdrawReturned>awaitSubmission"));
    }

    @Test void businessValidationDispatchesSkeletonErrors() throws Exception {
        var service = new ProcessModelBusinessValidationService(mock(RoleRepository.class),
            new WorkflowModelInvariantResolver(List.of(invariants)));

        String baseline = read(V4);
        var baselineResult = service.validate(baseline, ProcessModelScopeType.PLATFORM, null);
        assertThat(baselineResult.errors()).isEmpty();
        assertThat(baselineResult.warnings()).isNotEmpty(); // generic warnings are preserved

        String tampered = baseline.replace("id=\"awaitResubmission\"", "id=\"awaitResubmissionX\"");
        var tamperedResult = service.validate(tampered, ProcessModelScopeType.PLATFORM, null);
        assertThat(tamperedResult.errors())
            .anyMatch(error -> error.contains("缺少节点 awaitResubmission"));
    }

    private static String read(String resource) throws Exception {
        try (var in = DemoUsageApprovalModelInvariantsTest.class.getClassLoader()
            .getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Document parse(String xml) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        return factory.newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }
}
