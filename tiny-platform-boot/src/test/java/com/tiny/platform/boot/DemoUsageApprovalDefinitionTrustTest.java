package com.tiny.platform.boot;

import com.tiny.platform.workflow.api.WorkflowModelInvariantResolver;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.repository.ProcessDefinition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Step 3: the PBAC direct-assignment trust root no longer compares bytes. This pins both the new
 * predicate and the exact authorization-set change observed in the local database, so the change
 * is reproducible without a live MySQL instance.
 *
 * <p>Byte lock (before) trusted v2/v3/v4; the v4 skeleton (after) trusts v4 only. The widening
 * described in draft 8.5 is a rule-level widening for future deployments, not a change to the
 * definitions that currently exist.
 */
class DemoUsageApprovalDefinitionTrustTest {

    private static final String KEY = "tiny_demo_usage_approval";
    private static final String LEGACY = "processes/demo-usage-approval-legacy.xml";
    private static final String PREVIOUS = "processes/demo-usage-approval-v2.xml";
    private static final String CANONICAL = "processes/demo-usage-approval.bpmn";
    private static final String REVIEWED = "processes/demo-usage-approval-reviewed.xml";
    private static final String V4 = "processes/demo-usage-approval-return-withdraw.xml";

    private final WorkflowModelInvariantResolver resolver =
        new WorkflowModelInvariantResolver(List.of(new DemoUsageApprovalModelInvariants()));

    record Deployed(String version, byte[] bytes) {}

    @Test void v4SkeletonAndItsNormalizedDeploymentAreTrusted() throws Exception {
        assertThat(trusted(bytes(V4))).isTrue();
        // ACT_GE_BYTEARRAY holds the BpmnValidationHelper-normalized form of v4.
        assertThat(trusted(normalizedV4())).isTrue();
    }

    @Test void olderDefinitionsAreRejected() throws Exception {
        for (String resource : List.of(LEGACY, PREVIOUS, REVIEWED)) {
            assertThat(trusted(bytes(resource))).as(resource).isFalse();
        }
    }

    @Test void theUpgradedCanonicalModelIsTrusted() throws Exception {
        // Step 6 upgraded the canonical resource to the v4 skeleton and restored discardFlow.
        assertThat(trusted(bytes(CANONICAL))).isTrue();
    }

    @Test void mismatchedKeyOrTenantIsRejected() throws Exception {
        assertThat(trusted(bytes(V4), "another_process", null, null, resolver, stream(bytes(V4)))).isFalse();
        assertThat(trusted(bytes(V4), KEY, null, "7", resolver, stream(bytes(V4)))).isFalse();
    }

    @Test void missingSkeletonDeclarationIsRejected() throws Exception {
        // No declaration must never mean "no errors": a renamed process@id cannot bypass the gate.
        assertThat(trusted(bytes(V4), KEY, null, null,
            new WorkflowModelInvariantResolver(List.of()), stream(bytes(V4)))).isFalse();
        assertThat(trusted(bytes(V4), KEY, null, null, null, stream(bytes(V4)))).isFalse();
    }

    @Test void unreadableOrMalformedModelIsRejected() throws Exception {
        assertThat(trusted(bytes(V4), KEY, null, null, resolver, null)).isFalse();
        assertThat(trusted("<not-xml".getBytes(StandardCharsets.UTF_8),
            KEY, null, null, resolver, stream("<not-xml".getBytes(StandardCharsets.UTF_8)))).isFalse();

        var models = mock(RepositoryService.class);
        var definition = definition(KEY, null);
        when(models.getResourceAsStream("dep", "model.bpmn"))
            .thenThrow(new IllegalStateException("deployment bytes unavailable"));
        assertThat(DemoUsageApprovalWorkflowAdapter.verifiesSkeleton(models, definition, null, resolver)).isFalse();
    }

    @Test void authoritySetShrinksFromThreeDefinitionsToV4Only() throws Exception {
        byte[] legacy = bytes(LEGACY);
        List<byte[]> whitelist = List.of(bytes(CANONICAL), bytes(PREVIOUS), bytes(REVIEWED),
            bytes(V4), normalizedV4());
        var deployed = List.of(
            new Deployed("v1", legacy),
            new Deployed("v2", bytes(PREVIOUS)),
            new Deployed("v3", bytes(REVIEWED)),
            new Deployed("v4", normalizedV4()));

        // Before: byte whitelist (legacy is explicitly denied).
        assertThat(deployed.stream()
                .filter(item -> byteLock(item.bytes(), legacy, whitelist))
                .map(Deployed::version).toList())
            .containsExactly("v2", "v3", "v4");
        // After: v4 skeleton validation only.
        assertThat(deployed.stream()
                .filter(item -> trusted(item.bytes()))
                .map(Deployed::version).toList())
            .containsExactly("v4");
    }

    private boolean trusted(byte[] model) {
        return trusted(model, KEY, null, null, resolver, stream(model));
    }

    private static boolean trusted(byte[] model, String key, String tenant, String definitionTenant,
                                   WorkflowModelInvariantResolver resolver, InputStream stream) {
        var models = mock(RepositoryService.class);
        var definition = definition(key, definitionTenant);
        when(models.getResourceAsStream("dep", "model.bpmn")).thenReturn(stream);
        return DemoUsageApprovalWorkflowAdapter.verifiesSkeleton(models, definition, tenant, resolver);
    }

    private static ProcessDefinition definition(String key, String tenant) {
        var definition = mock(ProcessDefinition.class);
        when(definition.getKey()).thenReturn(key);
        when(definition.getTenantId()).thenReturn(tenant);
        when(definition.getDeploymentId()).thenReturn("dep");
        when(definition.getResourceName()).thenReturn("model.bpmn");
        return definition;
    }

    private static InputStream stream(byte[] model) {
        return new ByteArrayInputStream(model);
    }

    private static boolean byteLock(byte[] model, byte[] legacy, List<byte[]> whitelist) {
        if (Arrays.equals(model, legacy)) return false;
        return whitelist.stream().anyMatch(entry -> Arrays.equals(model, entry));
    }

    private static byte[] bytes(String resource) throws Exception {
        return read(resource).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] normalizedV4() throws Exception {
        return new BpmnValidationHelper().fixBpmnValidationErrors(read(V4))
            .getBytes(StandardCharsets.UTF_8);
    }

    private static String read(String resource) throws Exception {
        try (var in = DemoUsageApprovalDefinitionTrustTest.class.getClassLoader()
            .getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
