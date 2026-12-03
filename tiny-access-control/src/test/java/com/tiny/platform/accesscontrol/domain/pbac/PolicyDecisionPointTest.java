package com.tiny.platform.accesscontrol.domain.pbac;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Flag;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Not;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Value;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PolicyDecisionPointTest {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final Scope TENANT = new Scope(ScopeKind.TENANT, "tenant-1");
    private static final String APPROVE = "workflow:task:approve";
    private static final String EDIT = "workflow:task:edit";
    private static final Attribute UNIT = new Attribute(Namespace.RESOURCE, "unitId");
    private final PolicyDecisionPoint evaluator = new PolicyDecisionPoint();

    private PolicyModel.Decision evaluate(Request request, List<Grant> grants, List<Policy> policies,
                                         Set<String> capabilities) {
        return evaluator.evaluate(request, grants, policies, List.of(), capabilities);
    }

    private Request request(Map<Attribute, Value> facts) {
        return new Request("user-1", TENANT, TENANT, APPROVE, "task", true, facts, NOW);
    }
    private Grant grant(String id, String action, String unit) {
        return new Grant(id, "source-" + id, "user-1", TENANT, action, "task",
            new Equal(UNIT, new Text(unit)), NOW.minusSeconds(60), NOW.plusSeconds(60));
    }
    private Policy allow(String id, Set<String> obligations) {
        return new Policy(id, TENANT, APPROVE, "task", Effect.ALLOW, new Constant(true), obligations);
    }

    @Test
    void retainsActionResourceCorrelationAcrossRoles() {
        var grants = List.of(grant("approve-a", APPROVE, "a"), grant("edit-b", EDIT, "b"));
        var policies = List.of(allow("allow", Set.of()));
        assertEquals(Outcome.ALLOW, evaluate(request(Map.of(UNIT, new Text("a"))),
            grants, policies, Set.of()).outcome());
        assertEquals(Outcome.NOT_APPLICABLE, evaluate(request(Map.of(UNIT, new Text("b"))),
            grants, policies, Set.of()).outcome());
    }

    @Test
    void denyOverridesAllowRegardlessOfOrder() {
        var deny = new Policy("deny", TENANT, APPROVE, "task", Effect.DENY,
            new Constant(true), Set.of());
        for (var policies : List.of(List.of(allow("allow", Set.of()), deny),
            List.of(deny, allow("allow", Set.of())))) {
            assertEquals(Outcome.DENY, evaluate(request(Map.of(UNIT, new Text("a"))),
                List.of(grant("g", APPROVE, "a")), policies, Set.of()).outcome());
        }
    }

    @Test
    void missingOrWrongTypeAttributesNeverBecomeAllowUnderNegation() {
        var deny = new Policy("deny", TENANT, APPROVE, "task", Effect.DENY,
            new Not(new Equal(new Attribute(Namespace.SUBJECT, "active"), new Flag(true))), Set.of());
        var policies = List.of(allow("allow", Set.of()), deny);
        for (Map<Attribute, Value> facts : List.<Map<Attribute, Value>>of(Map.of(UNIT, new Text("a")),
            Map.of(UNIT, new Text("a"), new Attribute(Namespace.SUBJECT, "active"), new Text("true")))) {
            assertEquals(Outcome.INDETERMINATE, evaluate(request(facts),
                List.of(grant("g", APPROVE, "a")), policies, Set.of()).outcome());
        }
    }

    @Test
    void selfReviewConstraintUsesTrustedRelationshipAndFailsClosedOnIncompleteFacts() {
        var subject = new Attribute(Namespace.SUBJECT, "id");
        var requester = new Attribute(Namespace.RESOURCE, "requestedBy");
        var same = new PolicyModel.Same(subject, requester);
        var constraint = new PolicyModel.PlatformConstraint("no-self-review", APPROVE, "task", same);
        var grants = List.of(grant("g", APPROVE, "a"));
        var policies = List.of(allow("allow", Set.of()));
        assertEquals(Outcome.DENY, evaluator.evaluate(request(Map.of(UNIT, new Text("a"),
            subject, new Text("user-1"), requester, new Text("user-1"))),
            grants, policies, List.of(constraint), Set.of()).outcome());
        assertEquals(Outcome.ALLOW, evaluator.evaluate(request(Map.of(UNIT, new Text("a"),
            subject, new Text("user-1"), requester, new Text("user-2"))),
            grants, policies, List.of(constraint), Set.of()).outcome());
        for (Map<Attribute, Value> facts : List.<Map<Attribute, Value>>of(
            Map.of(UNIT, new Text("a")),
            Map.of(UNIT, new Text("a"), subject, new Text("user-1")),
            Map.of(UNIT, new Text("a"), requester, new Text("user-1")),
            Map.of(UNIT, new Text("a"), subject, new Text("user-1"), requester, new Flag(true)))) {
            assertEquals(Outcome.INDETERMINATE, evaluator.evaluate(request(facts), grants,
                policies, List.of(constraint), Set.of()).outcome());
            assertEquals(PolicyModel.Match.UNKNOWN, new Not(same).evaluate(facts));
        }
    }

    @Test
    void expiryIsExclusiveAndNeedsNoInvalidationEvent() {
        var expired = new Grant("g", "source", "user-1", TENANT, APPROVE, "task",
            new Constant(true), NOW.minusSeconds(60), NOW);
        assertEquals(Outcome.NOT_APPLICABLE, evaluate(request(Map.of()), List.of(expired),
            List.of(allow("allow", Set.of())), Set.of()).outcome());
    }

    @Test
    void crossTenantAndDisabledSubjectCannotBeRescuedByPolicy() {
        var cross = new Request("user-1", TENANT, new Scope(ScopeKind.TENANT, "tenant-2"),
            APPROVE, "task", true, Map.of(), NOW);
        var disabled = new Request("user-1", TENANT, TENANT, APPROVE, "task", false, Map.of(), NOW);
        for (var request : List.of(cross, disabled)) {
            assertEquals(Outcome.DENY, evaluate(request, List.of(grant("g", APPROVE, "a")),
                List.of(allow("allow", Set.of())), Set.of()).outcome());
        }
    }

    @Test
    void cannotDropObligationsFromLaterAllows() {
        var policies = List.of(allow("first", Set.of()), allow("second", Set.of("redact-secret")));
        var request = request(Map.of(UNIT, new Text("a")));
        var grants = List.of(grant("g", APPROVE, "a"));
        assertEquals(Outcome.INDETERMINATE, evaluate(request, grants, policies, Set.of()).outcome());
        var allowed = evaluate(request, grants, policies, Set.of("redact-secret"));
        assertEquals(Outcome.ALLOW, allowed.outcome());
        assertEquals(Set.of("redact-secret"), allowed.obligations());
    }

    @Test
    void missingGrantOrPolicyDoesNotGrantSelfAccess() {
        var missingGrant = evaluate(request(Map.of()), List.of(),
            List.of(allow("allow", Set.of("redact-secret"))), Set.of());
        assertEquals(Outcome.NOT_APPLICABLE, missingGrant.outcome());
        assertEquals("NO_COMPLETE_AUTHORIZATION", missingGrant.reason());
        assertEquals(Set.of(), missingGrant.grantIds());
        assertEquals(Set.of("allow"), missingGrant.policyIds());
        assertEquals(Set.of(), missingGrant.obligations());
        var missingPolicy = evaluate(request(Map.of(UNIT, new Text("a"))),
            List.of(grant("g", APPROVE, "a")), List.of(), Set.of());
        assertEquals(Outcome.NOT_APPLICABLE, missingPolicy.outcome());
        assertEquals("NO_COMPLETE_AUTHORIZATION", missingPolicy.reason());
        assertEquals(Set.of("g"), missingPolicy.grantIds());
        assertEquals(Set.of(), missingPolicy.policyIds());
        assertEquals(Set.of(), missingPolicy.obligations());
    }

    @Test
    void rejectsWildcardActionsAndDuplicateSnapshotIds() {
        assertThrows(IllegalArgumentException.class, () -> grant("g", "workflow:*", "a"));
        var g = grant("g", APPROVE, "a");
        assertEquals(Outcome.INDETERMINATE, evaluate(request(Map.of(UNIT, new Text("a"))),
            List.of(g, g), List.of(allow("allow", Set.of())), Set.of()).outcome());
    }

    @Test
    void registryRejectsAmbiguousMissingAndUnprotectedExecutionPoints() {
        var approve = new OperationRegistry.Operation(APPROVE, "task", Set.of("task.approve"), new AttributeSchema(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new OperationRegistry(List.of(approve,
            new OperationRegistry.Operation(EDIT, "task", Set.of("task.approve"), new AttributeSchema(Map.of())))));
        assertThrows(IllegalArgumentException.class,
            () -> new OperationRegistry.Operation(APPROVE, "task", Set.of(), new AttributeSchema(Map.of())));
        var registry = new OperationRegistry(List.of(approve));
        assertEquals(APPROVE, registry.requireExecutionPoint("task.approve").action());
        assertThrows(IllegalArgumentException.class, () -> registry.requireExecutionPoint("task.complete"));
    }
}
