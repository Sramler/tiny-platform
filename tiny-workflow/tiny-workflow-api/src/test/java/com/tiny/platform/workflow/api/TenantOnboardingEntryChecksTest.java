package com.tiny.platform.workflow.api;

import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.ActionRequirement;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.authorization.contracts.WorkflowOperationContracts;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TenantOnboardingEntryChecksTest {
    private static final String ENTRY = "workflow-business.platform_tenant_onboarding.start";
    private final List<ExecutionContract.Module> modules = List.copyOf(new WorkflowOperationContracts().modules());
    private OperationRegistry registry(String prefix) {
        return new OperationRegistry(List.of(
            new OperationRegistry.Operation(prefix + ":onboarding:start", "workflow-business-request", Set.of(ENTRY), new AttributeSchema(Map.of())),
            new OperationRegistry.Operation(prefix + ":definition:start", "workflow-definition", Set.of("workflow-definition.start"), new AttributeSchema(Map.of()))));
    }
    @Test void fixedOnboardingPreparationAndSubmissionRequireBothConfiguredStartActions() {
        var checks = OperationContracts.entryChecks(modules, ENTRY, registry("customer")).orElseThrow();
        assertEquals(List.of(Set.of("customer:onboarding:start", "customer:definition:start")), checks);
        assertTrue(ApiDependencyRules.matchesExecutionChecks("customer:onboarding:start", checks,
            List.of(new ActionRequirement(0, "customer:definition:start", false))));
        assertFalse(ApiDependencyRules.matchesExecutionChecks("customer:onboarding:start", checks, List.of()));
        assertFalse(ApiDependencyRules.matchesExecutionChecks("customer:onboarding:start", checks,
            List.of(new ActionRequirement(0, "customer:definition:start", false), new ActionRequirement(1, "customer:onboarding:start", false))));
        assertFalse(ApiDependencyRules.matchesExecutionChecks("customer:onboarding:start", checks,
            List.of(new ActionRequirement(0, "customer:definition:start", true))));
    }
    @Test void contractResolvesCurrentMappingsWithoutPromotingOtherFamilyPhases() {
        assertEquals(List.of(Set.of("changed:onboarding:start", "changed:definition:start")),
            OperationContracts.entryChecks(modules, ENTRY, registry("changed")).orElseThrow());
        assertTrue(OperationContracts.entryChecks(modules, "workflow-business.platform_tenant_onboarding.approve", registry("customer")).isEmpty());
        assertTrue(OperationContracts.entryChecks(modules, "workflow-business.platform_tenant_onboarding.manage", registry("customer")).isEmpty());
        assertTrue(OperationContracts.conditionalChecks(modules, ENTRY, registry("customer")).isEmpty());
    }
}
