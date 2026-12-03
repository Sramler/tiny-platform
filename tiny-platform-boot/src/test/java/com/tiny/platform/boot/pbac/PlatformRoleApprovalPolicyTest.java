package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Validates the deployable policy document, without activating it or substituting HTTP acceptance. */
class PlatformRoleApprovalPolicyTest {
    private static final Scope PLATFORM = new Scope(ScopeKind.PLATFORM, "platform");
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");

    private PolicyRelease release() throws Exception {
        try (var stream = getClass().getResourceAsStream("/pbac/platform-role-approval-candidate.json")) {
            assertNotNull(stream);
            var release = new PolicyReleaseCodec().decode(stream.readAllBytes());
            release.compile(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role-approval.approve","role-approval.cancel","role-approval.detail","role-approval.list","role-approval.precheck","role-approval.reject","role-approval.submit","role-delegation.grant","role-delegation.revoke")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()), Set.of());
            return release;
        }
    }

    private Map<Attribute, Value> facts() {
        return new HashMap<>(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), new Text("7"),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new Text("8"),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), new Text("9"),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new Text("PENDING"),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), new Flag(true),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")), new Flag(true),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), new Text("GRANT")));
    }

    private Outcome decide(String verb, Map<Attribute, Value> facts, boolean hasGrant,
                           boolean addBroadAllow) throws Exception {
        String action = "platform:role:approval:" + verb;
        var release = release();
        var policies = new ArrayList<>(release.policies());
        if (addBroadAllow) {
            policies.add(new Policy("broad-allow", PLATFORM, action, ("role-assignment-request"),
                Effect.ALLOW, new Constant(true), Set.of()));
        }
        var request = new Request("7", PLATFORM, PLATFORM, action, ("role-assignment-request"),
            true, facts, NOW);
        var grants = hasGrant ? List.of(new Grant("grant", "assignment:1", "7", PLATFORM, action,
            ("role-assignment-request"), new Constant(true), NOW.minusSeconds(1), NOW.plusSeconds(1)))
            : List.<Grant>of();
        return new PolicyDecisionPoint().evaluate(request, grants, policies, release.platformConstraints(),
            Set.of()).outcome();
    }

    @Test void candidateDoesNotSeedUnboundedDelegationAuthority() throws Exception {
        var release = release();
        for (String verb : List.of("grant", "revoke")) {
            String action = "platform:role:delegation:" + verb;
            var request = new Request("7", PLATFORM, PLATFORM, action, "role", true,
                Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new Text("2")), NOW);
            var grants = List.of(new Grant("grant", "assignment:1", "7", PLATFORM, action,
                "role", new Constant(true), NOW.minusSeconds(1), NOW.plusSeconds(1)));
            assertEquals(Outcome.NOT_APPLICABLE, new PolicyDecisionPoint().evaluate(request, grants,
                release.policies(), release.platformConstraints(), Set.of()).outcome());
        }
    }

    @Test void queuePolicyCannotSilentlyIgnoreUnsupportedAttributeResolvers() {
        var platform = new Scope(ScopeKind.PLATFORM, "platform");
        var release = new PolicyRelease(1, List.of(new Policy("invalid-object-query", platform,
            "platform:role:approval:list", "role-assignment-request-queue", Effect.ALLOW,
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")), new Flag(true)), Set.of())), List.of());
        assertThrows(IllegalArgumentException.class, () -> release.compile(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role-approval.approve","role-approval.cancel","role-approval.detail","role-approval.list","role-approval.precheck","role-approval.reject","role-approval.submit","role-delegation.grant","role-delegation.revoke")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()), Set.of()));
    }

    @Test void independentReviewerMayApproveOrRejectWithCurrentGrant() throws Exception {
        assertEquals(Outcome.ALLOW, decide("approve", facts(), true, false));
        assertEquals(Outcome.ALLOW, decide("reject", facts(), true, false));
        assertEquals(Outcome.NOT_APPLICABLE, decide("approve", facts(), false, false));
    }

    @Test void requesterAndBeneficiaryCannotReviewEvenWithBroadAllow() throws Exception {
        for (String verb : List.of("approve", "reject")) {
            for (var attribute : List.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")))) {
                var facts = facts(); facts.put(attribute, new Text("7"));
                assertEquals(Outcome.DENY, decide(verb, facts, true, true));
            }
        }
    }

    @Test void cancellationRequiresBothOwnerAndCurrentGrant() throws Exception {
        assertEquals(Outcome.DENY, decide("cancel", facts(), true, true));
        var facts = facts(); facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new Text("7"));
        assertEquals(Outcome.ALLOW, decide("cancel", facts, true, false));
        assertEquals(Outcome.NOT_APPLICABLE, decide("cancel", facts, false, false));
    }

    @Test void terminalObjectsWithoutTrustedReviewerCannotBeReplayedByBroadAllow() throws Exception {
        for (String status : List.of("APPLIED", "REJECTED", "CANCELED", "FAILED")) {
            for (String verb : List.of("approve", "reject", "cancel")) {
                var facts = facts(); facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new Text(status));
                assertNotEquals(Outcome.ALLOW, decide(verb, facts, true, true));
            }
        }
    }

    @Test void terminalReplayRequiresSameActionReviewerAndCurrentGrant() throws Exception {
        for (var entry : Map.of("approve", "APPLIED", "reject", "REJECTED", "cancel", "CANCELED").entrySet()) {
            var facts = facts();
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new Text(entry.getValue()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")), new Text("7"));
            if (entry.getKey().equals("cancel")) { facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")), new Text("7")); }
            assertEquals(Outcome.ALLOW, decide(entry.getKey(), facts, true, false));
            assertNotEquals(Outcome.ALLOW, decide(entry.getKey(), facts, false, false));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")), new Text("8"));
            assertEquals(Outcome.DENY, decide(entry.getKey(), facts, true, true));
        }
    }

    @Test void disabledRoleCannotBeGrantedButPendingRequestCanBeRejected() throws Exception {
        var facts = facts(); facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), new Flag(false));
        assertEquals(Outcome.DENY, decide("approve", facts, true, true));
        assertEquals(Outcome.ALLOW, decide("reject", facts, true, false));
    }

    @Test void missingRequiredFactsFailClosed() throws Exception {
        for (var attribute : List.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")))) {
            var facts = facts(); facts.remove(attribute);
            assertEquals(Outcome.INDETERMINATE, decide("approve", facts, true, true));
        }
    }
}
