package com.tiny.platform.authorization.contracts;

import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Deployment action names are supplied by configuration, never copied into an entry contract. */
class AuditEntryChecksTest {
    private static final Set<String> MODULES = Set.of("authorization-audit-read", "authentication-audit-read");
    private final List<ExecutionContract.Module> modules = new IdentityAccessOperationContracts().modules().stream()
        .filter(module -> MODULES.contains(module.id())).toList();

    private OperationRegistry configured(String prefix) {
        var operations = new ArrayList<OperationRegistry.Operation>();
        int index = 0;
        for (var module : modules) for (var contract : module.operations())
            operations.add(new OperationRegistry.Operation(prefix + ":audit:operation-" + index++,
                contract.resourceType(), contract.executionPoints(), contract.attributeSchema()));
        return new OperationRegistry(operations);
    }

    @Test void reviewedAuditQueriesFollowConfiguredActionsWithoutGrantingIndependentRead() {
        var registry = configured("customer");
        int reviewed = 0;
        for (var module : modules) for (var contract : module.operations()) for (String point : contract.entryChecks().keySet()) {
            String action = registry.requireExecutionPoint(point).action();
            var checks = OperationContracts.entryChecks(modules, point, registry).orElseThrow();
            assertEquals(List.of(Set.of(action)), checks);
            assertTrue(ApiDependencyRules.matchesExecutionChecks(action, checks, List.of()));
            assertTrue(ApiDependencyRules.matchesExecutionChecks(action, checks,
                List.of(new ApiDependencyRules.ActionRequirement(0, action, false))));
            assertFalse(ApiDependencyRules.matchesExecutionChecks(action, checks,
                List.of(new ApiDependencyRules.ActionRequirement(0, "customer:independent:read", false))));
            assertFalse(ApiDependencyRules.matchesExecutionChecks(action, checks,
                List.of(new ApiDependencyRules.ActionRequirement(0, "customer:independent:read", true))));
            reviewed++;
        }
        assertEquals(16, reviewed);
    }

    @Test void exportChecksStayDistinctFromQueryAndOppositeScopeActions() {
        var registry = configured("customer");
        for (String domain : List.of("platform", "tenant")) for (String family : List.of("authorization", "authentication")) {
            String prefix = domain + "-" + family + "-audit.";
            String export = registry.requireExecutionPoint(prefix + "export").action();
            String read = registry.requireExecutionPoint(prefix + "list").action();
            String otherScope = registry.requireExecutionPoint((domain.equals("platform") ? "tenant" : "platform")
                + "-" + family + "-audit.export").action();
            var checks = OperationContracts.entryChecks(modules, prefix + "export", registry).orElseThrow();
            assertNotEquals(read, export);
            assertFalse(ApiDependencyRules.matchesExecutionChecks(export, checks,
                List.of(new ApiDependencyRules.ActionRequirement(0, read, false))));
            assertFalse(ApiDependencyRules.matchesExecutionChecks(export, checks,
                List.of(new ApiDependencyRules.ActionRequirement(0, otherScope, false))));
        }
    }

    @Test void customerActionRemappingDoesNotChangeExecutableContractsOrFactTypes() {
        var first = configured("first");
        var second = configured("second");
        for (var module : modules) {
            ExecutionContract.materialize(module, first);
            ExecutionContract.materialize(module, second);
            for (var contract : module.operations()) for (String point : contract.entryChecks().keySet()) {
                assertNotEquals(OperationContracts.entryChecks(modules, point, first),
                    OperationContracts.entryChecks(modules, point, second));
                assertEquals(contract.attributeSchema(), second.requireExecutionPoint(point).attributeSchema());
            }
        }
    }

    @Test void unrelatedSelfServiceAndRetentionContractsAreNotMarkedReviewed() {
        assertTrue(OperationContracts.entryChecks(modules, "self-authentication-audit.list", configured("customer")).isEmpty());
        var retention = new IdentityAccessOperationContracts().modules().stream()
            .filter(module -> module.id().equals("authorization-audit-retention")).findFirst().orElseThrow();
        assertTrue(retention.operations().stream().allMatch(contract -> contract.entryChecks().isEmpty()));
    }
}
