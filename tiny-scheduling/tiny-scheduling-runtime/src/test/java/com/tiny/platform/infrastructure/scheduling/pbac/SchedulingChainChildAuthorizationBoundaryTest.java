package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

/** Exercises the production child PEP, not just graph-diff or contract registration. */
class SchedulingChainChildAuthorizationBoundaryTest {
    private static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    private final OperationRegistry registry = OperationRegistry.aggregate(List.of(ExecutionContract.materialize(
            OperationContracts.requireModule("scheduling-chain-version"),
            com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
    record Case(boolean platform, String kind, String verb) {
        String executionPoint() { return (platform ? "platform." : "tenant.") + "scheduling.chain-" + kind + "." + verb; }
    }
    static Stream<Case> operations() {
        return Stream.of(true, false).flatMap(platform -> Stream.of("node", "edge")
                .flatMap(kind -> Stream.of("create", "update", "delete").map(verb -> new Case(platform, kind, verb))));
    }
    @ParameterizedTest @MethodSource("operations")
    void matchingObjectSourceAllowsEveryChildOperation(Case operation) {
        var audit = new ArrayList<PbacExecutionService.AuditRecord>();
        execute(operation, authority(operation, "9", true, false), audit);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst().decision().outcome()).isEqualTo(PolicyModel.Outcome.ALLOW);
    }
    @ParameterizedTest @MethodSource("operations")
    void anotherChainCannotBorrowSameActionGrant(Case operation) {
        var audit = new ArrayList<PbacExecutionService.AuditRecord>();
        assertThatThrownBy(() -> execute(operation, authority(operation, "10", true, false), audit))
                .isInstanceOf(PbacExecutionService.AuthorizationRejected.class);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst().decision().outcome()).isNotEqualTo(PolicyModel.Outcome.ALLOW);
    }
    @ParameterizedTest @MethodSource("operations")
    void explicitDenyWinsOverMatchingSource(Case operation) {
        var audit = new ArrayList<PbacExecutionService.AuditRecord>();
        assertThatThrownBy(() -> execute(operation, authority(operation, "9", true, true), audit))
                .isInstanceOf(PbacExecutionService.AuthorizationRejected.class);
        assertThat(audit.getFirst().decision().outcome()).isEqualTo(PolicyModel.Outcome.DENY);
    }
    @ParameterizedTest @MethodSource("operations")
    void revokedSourceCannotExecuteWithOtherwiseValidAuthority(Case operation) {
        var audit = new ArrayList<PbacExecutionService.AuditRecord>();
        assertThatThrownBy(() -> execute(operation, authority(operation, "9", false, false), audit))
                .isInstanceOf(PbacExecutionService.AuthorizationRejected.class);
        assertThat(audit.getFirst().decision().outcome()).isNotEqualTo(PolicyModel.Outcome.ALLOW);
    }
    private SchedulingChainGraphAuthorization.Authority authority(Case test, String chain, boolean granted, boolean denied) {
        var scope = new PolicyModel.Scope(test.platform ? PolicyModel.ScopeKind.PLATFORM : PolicyModel.ScopeKind.TENANT,
                test.platform ? "platform" : "7");
        var operation = registry.requireExecutionPoint(test.executionPoint());
        var policies = new ArrayList<PolicyModel.Policy>();
        policies.add(new PolicyModel.Policy("allow", scope, operation.action(), operation.resourceType(), PolicyModel.Effect.ALLOW,
                new PolicyModel.Constant(true), Set.of()));
        if (denied) policies.add(new PolicyModel.Policy("deny", scope, operation.action(), operation.resourceType(), PolicyModel.Effect.DENY,
                new PolicyModel.Constant(true), Set.of()));
        List<PolicyModel.Grant> grants = granted ? List.of(new PolicyModel.Grant("grant", "source", "1", scope,
                operation.action(), operation.resourceType(), new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "chainId"),
                new PolicyModel.Text(chain)), NOW.minusSeconds(1), NOW.plusSeconds(60))) : List.of();
        return new SchedulingChainGraphAuthorization.Authority(1, scope, test.platform, "UNKNOWN",
                new PolicyBundle(1, policies, registry, Set.of(), List.of()), grants, NOW, NOW.plusSeconds(30));
    }
    private void execute(Case test, SchedulingChainGraphAuthorization.Authority authority,
                         List<PbacExecutionService.AuditRecord> audit) {
        var node = new SchedulingChainGraph.Node("task", "TASK", "7", null, "Task", null, 60, 0, null, null, null);
        var edge = new SchedulingChainGraphChanges.StoredEdge("DEPENDENCY", "first", "task", null);
        var plan = test.kind.equals("node") ? new SchedulingChainGraphChanges.Plan(List.of(
                new SchedulingChainGraphChanges.NodeChange(test.verb, "task", test.verb.equals("create") ? null : node,
                        test.verb.equals("delete") ? null : node)), List.of()) : new SchedulingChainGraphChanges.Plan(List.of(), List.of(
                new SchedulingChainGraphChanges.EdgeChange(test.verb, "first-task", test.verb.equals("create") ? null : edge,
                        test.verb.equals("delete") ? null : edge)));
        var version = new SchedulingChainGraphAuthorization.Version("99", "9", "2", "1", "DRAFT", "1", null);
        new SchedulingChainGraphAuthorization(registry, Clock.fixed(NOW, ZoneOffset.UTC), audit::add)
                .children(authority, version, null, plan);
    }
}
