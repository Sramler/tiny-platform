package com.tiny.platform.accesscontrol.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PermissionRequirementEvaluatorTest {

    private final PermissionRequirementEvaluator evaluator = new PermissionRequirementEvaluator();

    @Test
    void shouldApplyAndWithinGroupAndOrAcrossGroups() {
        var result = evaluator.evaluate(List.of(
            new PermissionRequirementEvaluator.Requirement(0, "tenant:read", false, true),
            new PermissionRequirementEvaluator.Requirement(0, "tenant:write", false, true),
            new PermissionRequirementEvaluator.Requirement(1, "tenant:admin", false, true)
        ), List.of("tenant:admin"));

        assertTrue(result.allowed());
        assertEquals(1, result.requirementGroup());
    }

    @Test
    void shouldFailClosedForDisabledPermissionAndSupportModuleWildcard() {
        var disabled = evaluator.evaluate(
            List.of(new PermissionRequirementEvaluator.Requirement(0, "tenant:read", false, false)),
            List.of("tenant:*")
        );
        var wildcard = evaluator.evaluate(
            List.of(new PermissionRequirementEvaluator.Requirement(0, "tenant:read", false, true)),
            List.of("tenant:*")
        );

        assertFalse(disabled.allowed());
        assertEquals("REQUIREMENT_PERMISSION_DISABLED", disabled.reason());
        assertTrue(wildcard.allowed());
    }

    @Test
    void shouldHonorNegatedRequirementsAndRejectMissingRows() {
        var negated = evaluator.evaluate(
            List.of(new PermissionRequirementEvaluator.Requirement(0, "tenant:blocked", true, true)),
            List.of("tenant:read")
        );
        var missing = evaluator.evaluate(List.of(), List.of("tenant:*"));

        assertTrue(negated.allowed());
        assertFalse(missing.allowed());
        assertEquals("REQUIREMENT_ROWS_MISSING_FAIL_CLOSED", missing.reason());
    }
}
