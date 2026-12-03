package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PolicyPublicationTest {
    private final Instant now = Instant.parse("2026-10-01T00:00:00Z");
    private final String digest = "a".repeat(64);
    private PolicyRelease release(long epoch) {
        return new PolicyRelease(epoch, List.of(policy(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())), policy(PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))), List.of());
    }
    private Policy policy(String action) {
        return new Policy(action, PolicyPublication.PLATFORM, action, PolicyPublication.RESOURCE, Effect.ALLOW,
            new Constant(true), Set.of());
    }
    private PolicyPublication.Actor actor(String id, String action, boolean enabled, boolean granted) {
        return new PolicyPublication.Actor(new Request(id, PolicyPublication.PLATFORM, PolicyPublication.PLATFORM,
            action, PolicyPublication.RESOURCE, enabled, Map.of(), now), granted ? List.of(new Grant(id, "source-" + id,
            id, PolicyPublication.PLATFORM, action, PolicyPublication.RESOURCE, new Constant(true), now.minusSeconds(1),
            now.plusSeconds(10))) : List.of());
    }
    private PolicyPublication.Evidence evidence(String approver, boolean enabled, boolean granted) {
        return new PolicyPublication.Evidence(digest, 1, actor("proposer", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, true),
            actor(approver, PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), enabled, granted), now, now.plusSeconds(5));
    }
    private void authorize(PolicyRelease active, PolicyRelease candidate, PolicyPublication.Evidence evidence, Instant at) {
        PolicyPublication.authorize(active, candidate, digest, evidence, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), at);
    }
    @Test void independentCurrentAuthorityAllowsExactCandidate() {
        assertDoesNotThrow(() -> authorize(release(1), release(2), evidence("reviewer", true, true), now));
    }
    @Test void sameActorDisabledAndRevokedAuthorityCannotPublish() {
        assertThrows(SecurityException.class, () -> authorize(release(1), release(2), evidence("proposer", true, true), now));
        assertThrows(SecurityException.class, () -> authorize(release(1), release(2), evidence("reviewer", false, true), now));
        assertThrows(SecurityException.class, () -> authorize(release(1), release(2), evidence("reviewer", true, false), now));
    }
    @Test void candidateCannotAuthorizeItselfOrChangeControlPolicy() {
        assertThrows(SecurityException.class, () -> authorize(new PolicyRelease(1, List.of(), List.of()), release(2), evidence("reviewer", true, true), now));
        assertThrows(SecurityException.class, () -> authorize(release(1), new PolicyRelease(2, List.of(), List.of()), evidence("reviewer", true, true), now));
    }
    @Test void oldEpochExpiredOrRegressedApprovalCannotPublish() {
        var evidence = evidence("reviewer", true, true);
        assertThrows(SecurityException.class, () -> authorize(release(2), release(3), evidence, now));
        assertThrows(SecurityException.class, () -> authorize(release(1), release(2), evidence, now.plusSeconds(5)));
        assertThrows(SecurityException.class, () -> authorize(release(1), release(2), evidence, now.minusNanos(1)));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorize(release(1), release(2), "b".repeat(64), evidence, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
    }
    @Test void actualProposalAuthorizationRejectsInlineSecondaryVerification() {
        var old=release(1);var policies=new ArrayList<>(old.policies());
        policies.add(new Policy("inline-step-up",PolicyPublication.PLATFORM,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),
            ("native-identity"),Effect.ALLOW,
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT")),Set.of()));
        var candidate=new PolicyRelease(2,policies,List.of());
        var failure=assertThrows(IllegalArgumentException.class,()->PolicyPublication.authorizeProposal(
            old,candidate,actor("proposer",PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),true,true),PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),now));
        assertTrue(failure.getMessage().contains("resource security"));
    }
    @Test void metadataAggregationRejectsAnyAmbiguity() {
        var module = new OperationRegistry.Module("control", PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());
        assertEquals(3, OperationRegistry.aggregate(List.of(module)).operations().size());
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.aggregate(List.of(module, module)));
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.aggregate(List.of(module,
            new OperationRegistry.Module("other", module.operations()))));
        assertThrows(IllegalArgumentException.class, () -> OperationRegistry.aggregate(List.of()));
    }

    @Test void proposalCreationRechecksCurrentAuthorityAndCannotStageControlChanges() {
        var proposer = actor("proposer", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, true);
        assertDoesNotThrow(() -> PolicyPublication.authorizeProposal(release(1), release(2), proposer, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorizeProposal(release(1), release(3), proposer, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorizeProposal(release(1), new PolicyRelease(2, List.of(), List.of()), proposer, PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorizeProposal(release(1), release(2),
            actor("proposer", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, false), PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
    }

    @Test void readingPolicyDocumentsRequiresItsOwnGrantAndCurrentPolicy() {
        var active = new PolicyRelease(1, List.of(policy(PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))), List.of());
        assertDoesNotThrow(() -> PolicyPublication.authorizeControlOperation(active,
            actor("reader", PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, true), PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorizeControlOperation(active,
            actor("reader", PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, true), PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
        assertThrows(SecurityException.class, () -> PolicyPublication.authorizeControlOperation(release(1),
            actor("reader", PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true, true), PolicyPublication.READ(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), now));
    }
}
