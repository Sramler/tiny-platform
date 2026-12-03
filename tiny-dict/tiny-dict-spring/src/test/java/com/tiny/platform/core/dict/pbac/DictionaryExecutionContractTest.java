package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.authorization.contracts.DictionaryOperationContracts;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

/** Compares the reviewed entry contract with the real dictionary transaction PEP and action resolution. */
class DictionaryExecutionContractTest {
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final PolicyModel.Attribute ID = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id");
    private static final List<ExecutionContract.Module> MODULES = List.copyOf(new DictionaryOperationContracts().modules());

    @Test void reviewedCoverageKeepsPlatformTenantAndOverlayBoundaries() {
        var platform = MODULES.stream().filter(m -> m.id().equals("platform-dictionary")).findFirst().orElseThrow();
        var tenant = MODULES.stream().filter(m -> m.id().equals("tenant-dictionary")).findFirst().orElseThrow();
        assertEquals(19, points(platform).size());
        assertEquals(23, points(tenant).size());
        for (var module : MODULES) for (var contract : module.operations()) {
            assertEquals(contract.executionPoints(), contract.entryChecks().keySet());
            for (String point : contract.executionPoints())
                assertEquals(List.of(Set.of(point)), contract.entryChecks().get(point), point);
        }
        OperationContracts.validateEntryChecks(MODULES);
    }

    @TestFactory Stream<DynamicTest> eachReviewedEntryUsesConfiguredActionAndKeepsObjectAndRevocationChecks() {
        var registry = configuredRegistry();
        return MODULES.stream().flatMap(m -> m.operations().stream()).flatMap(c -> c.executionPoints().stream())
            .sorted().map(point -> DynamicTest.dynamicTest(point, () -> {
                var operation = registry.requireExecutionPoint(point);
                var checks = OperationContracts.entryChecks(MODULES, point, registry).orElseThrow();
                assertEquals(List.of(Set.of(operation.action())), checks);
                assertTrue(operation.action().startsWith("customer:dictionary:operation-"));
                var scope = point.startsWith("platform-")
                    ? new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform")
                    : new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "7");
                var condition = new PolicyModel.Equal(ID, new PolicyModel.Text("42"));
                var grant = new PolicyModel.Grant("grant", "source", "15", scope, operation.action(),
                    operation.resourceType(), condition, NOW.minusSeconds(1), NOW.plusSeconds(60));
                var allow = new PolicyModel.Policy("allow", scope, operation.action(), operation.resourceType(),
                    PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of());
                var release = new PolicyRelease(1, List.of(allow), List.of());
                var audits = new ArrayList<PbacExecutionService.AuditRecord>();

                execute(point, "42", registry, scope, List.of(grant), release, audits);
                assertEquals(1, audits.size());
                assertEquals(point, audits.getFirst().invocation().executionPoint());
                assertEquals(scope, audits.getFirst().scope());

                assertThrows(PbacExecutionService.AuthorizationRejected.class,
                    () -> execute(point, "43", registry, scope, List.of(grant), release, audits),
                    "A reviewed primary action does not remove the target condition");
                assertThrows(PbacExecutionService.AuthorizationRejected.class,
                    () -> execute(point, "42", registry, scope, List.of(), release, audits),
                    "No current source remains after revocation");
                var deny = new PolicyModel.Policy("deny", scope, operation.action(), operation.resourceType(),
                    PolicyModel.Effect.DENY, condition, Set.of());
                assertThrows(PbacExecutionService.AuthorizationRejected.class,
                    () -> execute(point, "42", registry, scope, List.of(grant),
                        new PolicyRelease(2, List.of(allow, deny), List.of()), audits),
                    "An explicit policy denial remains independent of entry coverage");
            }));
    }

    private static void execute(String point, String target, OperationRegistry registry, PolicyModel.Scope scope,
            List<PolicyModel.Grant> grants, PolicyRelease release, List<PbacExecutionService.AuditRecord> audit) {
        String[] parts = point.split("\\.");
        String kind = parts[1], suffix = parts[2];
        boolean write = Set.of("create", "update", "delete", "batch-delete").contains(suffix);
        String verb = write ? (suffix.equals("batch-delete") ? "delete" : suffix)
            : (kind.equals("override") ? suffix : "read");
        var object = Map.<String, Object>of("id", target);
        var facts = Map.<PolicyModel.Attribute, PolicyModel.Value>of(ID, new PolicyModel.Text(target));
        if (scope.kind() == PolicyModel.ScopeKind.PLATFORM) {
            var transaction = new PlatformDictionaryTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class, withSettings().mockMaker(org.mockito.MockMakers.INLINE)), registry, CLOCK, ZoneOffset.UTC, Duration.ofMinutes(5), audit::add);
            var context = new PlatformDictionaryTransaction.Context(registry, 15, kind, verb, release, scope, grants, Map.of(), NOW.plusSeconds(60));
            assertEquals(registry.requireExecutionPoint(point).action(), context.action());
            if (write) transaction.authorize(context, suffix, target, object, object);
            else transaction.authorizeRead(context, suffix, target, facts);
        } else {
            var transaction = new TenantDictionaryTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class, withSettings().mockMaker(org.mockito.MockMakers.INLINE)), registry, CLOCK, ZoneOffset.UTC, Duration.ofMinutes(5), audit::add);
            var context = new TenantDictionaryTransaction.Context(registry, 15, 7, kind, verb, release, scope, grants, Map.of(), NOW.plusSeconds(60));
            assertEquals(registry.requireExecutionPoint(point).action(), context.action());
            if (write) transaction.authorize(context, suffix, target, object, object);
            else transaction.authorizeRead(context, suffix, target, facts);
        }
    }

    private static OperationRegistry configuredRegistry() {
        var definitions = new ArrayList<OperationRegistry.Operation>();
        for (var module : MODULES) for (var contract : module.operations()) {
            definitions.add(new OperationRegistry.Operation("customer:dictionary:operation-" + definitions.size(),
                contract.resourceType(), contract.executionPoints(), contract.attributeSchema()));
        }
        return new OperationRegistry(definitions);
    }

    private static Set<String> points(ExecutionContract.Module module) {
        var points = new TreeSet<String>();
        module.operations().forEach(contract -> points.addAll(contract.executionPoints()));
        return points;
    }
}
