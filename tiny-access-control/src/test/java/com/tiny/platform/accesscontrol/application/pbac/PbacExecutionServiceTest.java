package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Snapshot;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.PlatformConstraint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class PbacExecutionServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final String ACTION = "workflow:task:approve";
    private static final Scope TENANT = new Scope(ScopeKind.TENANT, "tenant-1");
    private static final Invocation INVOCATION = new Invocation("task.approve", "task-7");
    private final OperationRegistry registry = new OperationRegistry(List.of(
        new OperationRegistry.Operation(ACTION, "task", Set.of("task.approve"), new AttributeSchema(Map.of(
            new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "suspended"), AttributeSchema.Type.FLAG,
            new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"), AttributeSchema.Type.TEXT)))));
    private final MutableClock clock = new MutableClock();

    private PbacExecutionService.Authority authority(Snapshot s) {
        return new PbacExecutionService.Authority(s.request().subjectId(), TENANT, true, s.grants(),
            s.bundle(), s.activeEpoch(), s.validUntil(), Map.of());
    }

    @Test void formEligibilityUsesTheObjectDecisionAndOnlyExecutionInvokesResourceVerification() {
        var audits = new ArrayList<PbacExecutionService.AuditRecord>();
        var service = service(normal(Set.of(), List.of()), audits::add, Map.of());
        var rejected = normal(Set.of(), List.of(new PlatformConstraint("deny", ACTION, "task", new Constant(true))));
        var calls = new AtomicInteger();
        var verification = new TrustedRiskFactsPort() {
            @Override public boolean supports(SubjectBinding subject) { return false; }
            @Override public Capture capture(SubjectBinding subject) { throw new AssertionError(); }
            @Override public void guardPhase(Capture capture, Instant until) { throw new AssertionError(); }
            @Override public Instant verifyOperation(Request request, Instant until) {
                throw new IllegalStateException("Verification required");
            }
        };
        try (var ignored = TrustedRiskFactsPip.bind(verification)) {
            org.junit.jupiter.api.Assertions.assertTrue(service.canInitiate(INVOCATION));
            org.junit.jupiter.api.Assertions.assertFalse(service(rejected, audits::add, Map.of()).canInitiate(INVOCATION));
            org.junit.jupiter.api.Assertions.assertTrue(audits.isEmpty());
            assertThrows(IllegalStateException.class, () -> service.execute(INVOCATION, calls::incrementAndGet));
            assertEquals(0, calls.get());
        }
    }

    @Test void objectEntryDerivesOperationAndRegistersCommitDeadline() {
        var deadlines = new ArrayList<Instant>();
        var s = normal(Set.of(), List.of());
        var service = PbacExecutionService.forObjects(registry, i -> authority(s),
            (i, a) -> new PbacExecutionService.Target(i.resourceId(), Map.of()), clock,
            audit -> assertEquals(ACTION, registry.requireExecutionPoint(audit.invocation().executionPoint()).action()),
            Map.of(), deadlines::add);
        assertEquals("done", service.execute(INVOCATION, () -> "done"));
        assertEquals(List.of(s.validUntil()), deadlines);
    }

    @Test void authorityCanExpireWhileReadingTargetBeforeSnapshotConstruction() {
        var snapshot = normal(Set.of(), List.of());
        var audits = new ArrayList<PbacExecutionService.AuditRecord>();
        var service = PbacExecutionService.forObjects(registry, ignored -> authority(snapshot),
            (invocation, authority) -> {
                clock.at = authority.validUntil();
                return new PbacExecutionService.Target(invocation.resourceId(), Map.of());
            }, clock, audits::add, Map.of(),
            deadline -> { throw new AssertionError("An expired decision cannot be committed"); });
        assertBlocked(service, "AUTHORIZATION_SNAPSHOT_STALE");
        assertEquals(1, audits.size());
        assertEquals("AUTHORIZATION_SNAPSHOT_STALE", audits.getFirst().decision().reason());
    }

    @Test void objectEntryRejectsTargetAndPrincipalSubstitution() {
        var s = normal(Set.of(), List.of());
        for (var target : List.of(new PbacExecutionService.Target("other", Map.of()),
            new PbacExecutionService.Target("task-7", Map.of(
                new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"), new PolicyModel.Text("other"))))) {
            var service = PbacExecutionService.forObjects(registry, i -> authority(s), (i, a) -> target,
                clock, audit -> {}, Map.of(), deadline -> {});
            var calls = new AtomicInteger();
            assertThrows(IllegalArgumentException.class, () -> service.execute(INVOCATION, calls::incrementAndGet));
            assertEquals(0, calls.get());
        }
    }

    @Test void objectEntryReloadsAuthorityAfterStepUpAndRejectsRevocation() {
        var s = normal(Set.of("step-up"), List.of());
        var reads = new AtomicInteger();
        var targets = new AtomicInteger();
        var service = PbacExecutionService.forObjects(registry, i -> {
            var a = authority(s);
            return reads.getAndIncrement() == 0 ? a : new PbacExecutionService.Authority(
                a.subjectId(), a.scope(), true, List.of(), a.bundle(), a.activeEpoch(), a.validUntil(), Map.of());
        }, (i, a) -> { targets.incrementAndGet(); return new PbacExecutionService.Target(i.resourceId(), Map.of()); },
            clock, audit -> {}, Map.of("step-up", i -> {}), deadline -> {});
        assertBlocked(service, "NO_COMPLETE_AUTHORIZATION");
        assertEquals(2, reads.get());
        assertEquals(2, targets.get());
    }

    @Test void unreferencedAuthenticationFactCannotShortenObjectDeadline() {
        var s = normal(Set.of(), List.of());
        var deadlines = new ArrayList<Instant>();
        var fact = new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "recentTotp");
        var a = authority(s);
        var service = PbacExecutionService.forObjects(registry, i -> new PbacExecutionService.Authority(
            a.subjectId(), a.scope(), true, a.grants(), a.bundle(), a.activeEpoch(), a.validUntil(),
            Map.of(fact, NOW.plusSeconds(1))), (i, ignored) -> new PbacExecutionService.Target(i.resourceId(), Map.of()),
            clock, audit -> {}, Map.of(), deadlines::add);
        service.execute(INVOCATION, () -> null);
        assertEquals(List.of(s.validUntil()), deadlines);
    }

    @Test void referencedFactRetainsItsExplicitDeadline() {
        var fact = new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "suspended");
        var s = normal(Set.of(), List.of());
        var bundle = new PolicyBundle(2, List.of(new Policy("conditional", TENANT, ACTION, "task", Effect.ALLOW,
            new PolicyModel.Equal(fact, new PolicyModel.Flag(false)), Set.of())), registry, Set.of(), List.of());
        var deadlines = new ArrayList<Instant>();
        var service = PbacExecutionService.forObjects(registry, i -> new PbacExecutionService.Authority(
            "user-1", TENANT, true, s.grants(), bundle, 2, s.validUntil(), Map.of(fact, NOW.plusSeconds(1))),
            (i,a) -> new PbacExecutionService.Target(i.resourceId(), Map.of(fact, new PolicyModel.Flag(false))),
            clock, audit -> {}, Map.of(), deadlines::add);
        service.execute(INVOCATION, () -> null);
        assertEquals(List.of(NOW.plusSeconds(1)), deadlines);
    }

    @Test void configurationChangeDuringAuditBlocksBusinessCallback() {
        var current=new java.util.concurrent.atomic.AtomicReference<>(new OperationRegistry(registry.operations(),"configuration-1"));
        var live=OperationRegistry.configured(current::get);
        var service=new PbacExecutionService(live, ignored->normal(Set.of(),List.of()),clock,
            audit->current.set(new OperationRegistry(registry.operations(),"configuration-2")),Map.of());
        assertBlocked(service,"OPERATION_CONFIGURATION_CHANGED");
    }

    private Snapshot snapshot(long epoch, long required, Instant validUntil, String resourceId,
                              String action, Set<String> obligations, List<PlatformConstraint> constraints) {
        var bundle = new PolicyBundle(epoch, List.of(new Policy("allow", TENANT, ACTION, "task",
            Effect.ALLOW, new Constant(true), obligations)), registry, obligations, constraints);
        var request = new Request("user-1", TENANT, TENANT, action, "task", true, Map.of(), NOW.minusSeconds(100));
        var grant = new Grant("grant", "source", "user-1", TENANT, ACTION, "task", new Constant(true),
            NOW.minusSeconds(1), NOW.plusSeconds(5));
        return new Snapshot(resourceId, request, List.of(grant), bundle, required, NOW, validUntil);
    }
    private Snapshot normal(Set<String> obligations, List<PlatformConstraint> constraints) {
        return snapshot(2, 2, NOW.plusSeconds(10), "task-7", ACTION, obligations, constraints);
    }
    private PbacExecutionService service(Snapshot snapshot, Consumer<PbacExecutionService.AuditRecord> audit,
                                         Map<String, Consumer<Invocation>> preconditions) {
        return new PbacExecutionService(registry, ignored -> snapshot, clock, audit, preconditions);
    }
    private void assertBlocked(PbacExecutionService service, String reason) {
        AtomicInteger calls = new AtomicInteger();
        var rejection = assertThrows(AuthorizationRejected.class,
            () -> service.execute(INVOCATION, calls::incrementAndGet));
        assertEquals(reason, rejection.decision().reason());
        assertEquals(0, calls.get());
    }

    @Test
    void runsPreconditionsAndAuditBeforeBusinessExactlyOnce() {
        List<String> sequence = new ArrayList<>();
        var service = service(normal(Set.of("approval"), List.of()), r -> {
                assertEquals("user-1", r.subjectId());
                assertEquals(TENANT, r.scope());
                assertEquals("task-7", r.invocation().resourceId());
                sequence.add("audit");
            },
            Map.of("approval", i -> sequence.add("approval")));
        assertEquals("done", service.execute(INVOCATION, () -> { sequence.add("business"); return "done"; }));
        assertEquals(List.of("approval", "audit", "business"), sequence);
    }

    @Test
    void platformDenyCannotBeOverriddenByTenantAllow() {
        var constraint = new PlatformConstraint("platform-ban", ACTION, "task", new Constant(true));
        assertBlocked(service(normal(Set.of(), List.of(constraint)), r -> {}, Map.of()), "PLATFORM_CONSTRAINT");
    }

    @Test
    void missingPlatformFactBlocksTenantAllow() {
        var constraint = new PlatformConstraint("platform-ban", ACTION, "task",
            new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "suspended"),
                new PolicyModel.Flag(true)));
        assertBlocked(service(normal(Set.of(), List.of(constraint)), r -> {}, Map.of()), "REQUIRED_ATTRIBUTE_UNKNOWN");
    }

    @Test
    void rejectsOldEpochExpiredAndFutureSnapshots() {
        var old = snapshot(1, 2, NOW.plusSeconds(10), "task-7", ACTION, Set.of(), List.of());
        assertBlocked(service(old, r -> {}, Map.of()), "AUTHORIZATION_SNAPSHOT_STALE");
        var futureRelease = snapshot(3, 2, NOW.plusSeconds(10), "task-7", ACTION, Set.of(), List.of());
        assertBlocked(service(futureRelease, r -> {}, Map.of()), "AUTHORIZATION_SNAPSHOT_STALE");
        var normal = normal(Set.of(), List.of());
        clock.at = NOW.plusSeconds(10);
        assertBlocked(service(normal, r -> {}, Map.of()), "AUTHORIZATION_SNAPSHOT_STALE");
        clock.at = NOW.minusSeconds(1);
        assertBlocked(service(normal, r -> {}, Map.of()), "AUTHORIZATION_SNAPSHOT_STALE");
    }

    @Test
    void refusesWrongActionOrResourceIdentity() {
        for (var snapshot : List.of(
            snapshot(2, 2, NOW.plusSeconds(10), "task-other", ACTION, Set.of(), List.of()),
            snapshot(2, 2, NOW.plusSeconds(10), "task-7", "workflow:task:edit", Set.of(), List.of()))) {
            assertBlocked(service(snapshot, r -> {}, Map.of()), "EXECUTION_BINDING_MISMATCH");
        }
    }

    @Test
    void incorrectFactTypeIsRejectedBeforeBusiness() {
        Snapshot original = normal(Set.of(), List.of());
        Request old = original.request();
        Request invalid = new Request(old.subjectId(), old.subjectScope(), old.resourceScope(), old.action(),
            old.resourceType(), true, Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "suspended"),
                new PolicyModel.Text("false")), old.now());
        Snapshot snapshot = new Snapshot(original.resourceId(), invalid, original.grants(), original.bundle(),
            original.activeEpoch(), original.observedAt(), original.validUntil());
        assertBlocked(service(snapshot, r -> {}, Map.of()), "ATTRIBUTE_SCHEMA_MISMATCH");
    }

    @Test
    void unknownObligationAndSlowPreconditionCannotReachBusiness() {
        var normal = normal(Set.of("approval"), List.of());
        assertBlocked(service(normal, r -> {}, Map.of()), "OBLIGATION_NOT_EXECUTABLE");
        assertBlocked(service(normal, r -> {}, Map.of("approval", i -> clock.at = NOW.plusSeconds(5))),
            "NO_COMPLETE_AUTHORIZATION");
    }

    @Test
    void slowAuditCannotExtendGrantLifetimeOrTrustRequestTime() {
        assertBlocked(service(normal(Set.of(), List.of()), r -> clock.at = NOW.plusSeconds(5), Map.of()),
            "NO_COMPLETE_AUTHORIZATION");
    }

    @Test
    void successfulStepUpMustReloadAuthorityAndCannotRescueRevokedGrant() {
        AtomicInteger reads = new AtomicInteger();
        Snapshot before = normal(Set.of("step-up"), List.of());
        Snapshot revoked = new Snapshot(before.resourceId(), before.request(), List.of(), before.bundle(),
            before.activeEpoch(), before.observedAt(), before.validUntil());
        var executor = new PbacExecutionService(registry, invocation -> reads.getAndIncrement() == 0 ? before : revoked,
            clock, record -> {}, Map.of("step-up", invocation -> {}));
        assertBlocked(executor, "NO_COMPLETE_AUTHORIZATION");
        assertEquals(2, reads.get());
    }

    @Test
    void newlyRequiredObligationAfterStepUpCannotBeSkipped() {
        AtomicInteger reads = new AtomicInteger();
        Snapshot before = normal(Set.of("step-up"), List.of());
        Snapshot after = snapshot(3, 3, NOW.plusSeconds(10), "task-7", ACTION,
            Set.of("step-up", "approval"), List.of());
        var executor = new PbacExecutionService(registry, invocation -> reads.getAndIncrement() == 0 ? before : after,
            clock, record -> {}, Map.of("step-up", invocation -> {}, "approval", invocation -> {}));
        assertBlocked(executor, "OBLIGATIONS_CHANGED_DURING_PRECONDITION");
    }

    @Test
    void failedAuditAndPreconditionPreventBusinessExecution() {
        AtomicInteger calls = new AtomicInteger();
        var failedAudit = service(normal(Set.of(), List.of()), r -> { throw new IllegalStateException("audit offline"); }, Map.of());
        assertThrows(IllegalStateException.class, () -> failedAudit.execute(INVOCATION, calls::incrementAndGet));
        var failedGate = service(normal(Set.of("approval"), List.of()), r -> {},
            Map.of("approval", i -> { throw new IllegalStateException("approval missing"); }));
        assertThrows(IllegalStateException.class, () -> failedGate.execute(INVOCATION, calls::incrementAndGet));
        assertEquals(0, calls.get());
    }

    @Test
    void unregisteredEntryAndUnavailableSourceNeverInvokeBusiness() {
        AtomicInteger calls = new AtomicInteger();
        var service = new PbacExecutionService(registry, i -> { throw new IllegalStateException("source offline"); },
            clock, r -> {}, Map.of());
        assertThrows(IllegalArgumentException.class,
            () -> service.execute(new Invocation("task.complete", "task-7"), calls::incrementAndGet));
        assertThrows(IllegalStateException.class, () -> service.execute(INVOCATION, calls::incrementAndGet));
        assertEquals(0, calls.get());
    }

    private static final class MutableClock extends Clock {
        private Instant at = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return at; }
    }
}
