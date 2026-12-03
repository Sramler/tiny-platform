package com.tiny.platform.accesscontrol.domain.pbac;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PolicyBundleTest {
    private static final String ACTION = "workflow:task:approve";
    private static final Scope TENANT = new Scope(ScopeKind.TENANT, "tenant-1");
    private final OperationRegistry registry = new OperationRegistry(List.of(
        new OperationRegistry.Operation(ACTION, "task", Set.of("task.approve"), new AttributeSchema(Map.of()))));

    private Policy policy(String action, String resourceType, Set<String> obligations) {
        return new Policy("p", TENANT, action, resourceType, Effect.ALLOW, new Constant(true), obligations);
    }
    private Request request(Scope scope) {
        return new Request("user", scope, scope, ACTION, "task", true, Map.of(), Instant.EPOCH);
    }

    @Test
    void rejectsUnknownActionWrongResourceAndUnsupportedObligationBeforePublication() {
        for (Policy policy : List.of(policy("workflow:task:edit", "task", Set.of()),
            policy(ACTION, "process", Set.of()), policy(ACTION, "task", Set.of("mask")))) {
            assertThrows(IllegalArgumentException.class,
                () -> new PolicyBundle(1, List.of(policy), registry, Set.of(), List.of()));
        }
    }

    @Test
    void rejectsInvalidPlatformConstraintsBeforePublication() {
        var valid = new PolicyModel.PlatformConstraint("ban", ACTION, "task", new Constant(true));
        assertThrows(IllegalArgumentException.class,
            () -> new PolicyBundle(1, List.of(), registry, Set.of(), List.of(valid, valid)));
        var wrong = new PolicyModel.PlatformConstraint("ban", ACTION, "process", new Constant(true));
        assertThrows(IllegalArgumentException.class,
            () -> new PolicyBundle(1, List.of(), registry, Set.of(), List.of(wrong)));
    }

    @Test
    void indexesExactScopeAndDefensivelyCopiesPolicyInput() {
        var policies = new ArrayList<>(List.of(policy(ACTION, "task", Set.of())));
        var bundle = new PolicyBundle(1, policies, registry, Set.of(), List.of());
        policies.clear();
        assertEquals(1, bundle.candidates(request(TENANT)).size());
        assertEquals(List.of(), bundle.candidates(request(new Scope(ScopeKind.TENANT, "tenant-2"))));
        assertThrows(UnsupportedOperationException.class, () -> bundle.candidates(request(TENANT)).clear());
    }

    @Test
    void rejectsDuplicatePolicyIdentityAndNonpositiveEpoch() {
        var policy = policy(ACTION, "task", Set.of());
        assertThrows(IllegalArgumentException.class,
            () -> new PolicyBundle(1, List.of(policy, policy), registry, Set.of(), List.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new PolicyBundle(0, List.of(policy), registry, Set.of(), List.of()));
    }
}
