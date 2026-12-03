package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.numbering.api.*;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DefaultNumberingServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T10:00:00Z");

    @Test
    void rejectsRuntimeAllocationWithoutTenantScope() {
        DefaultNumberingService service = new DefaultNumberingService(
                () -> null, (tenantId, ruleCode) -> { throw new AssertionError("must not load rule"); },
                (scope, requestId, initial, step, max) -> { throw new AssertionError("must not allocate"); },
                new RecordingStore(), Clock.fixed(NOW, ZoneOffset.UTC),
                DocumentNumberTransactionExecutor.passthrough());

        assertThrows(IllegalStateException.class, () -> service.generateAndBind(
                new GenerateNumberCommand("PO", "platform-request", "purchase_order", "po-1", null)));
    }

    @Test
    void reservesBindsAndVoidsWithinTrustedTenant() {
        RecordingStore store = new RecordingStore();
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "PO", 3, "PO-{date:yyyyMMdd}-{seq:4}",
                ResetCycle.DAY, ZoneOffset.UTC, 1, 1, null, Set.of(), true);
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(42, false),
                store, Clock.fixed(NOW, ZoneOffset.UTC),
                DocumentNumberTransactionExecutor.passthrough());

        GeneratedNumber reserved = service.reserve(new ReserveNumberCommand(
                "PO", "reserve-1", "purchase_order", null, NOW.plusSeconds(300)));
        assertEquals(7, reserved.allocationId());
        assertEquals("PO-20260827-0042", reserved.value());
        assertEquals(AllocationStatus.RESERVED, store.status);
        assertEquals("tenant-a", store.tenantId);

        service.bind(new BindNumberCommand(7, "purchase_order", "po-1", "bind-1"));
        assertEquals(AllocationStatus.BOUND, store.status);

        service.voidNumber(new VoidNumberCommand(7, "cancelled", "void-1"));
        assertEquals(AllocationStatus.VOIDED, store.status);
    }

    @Test
    void resolvesUserCodeFromAuthenticatedInvocationAndRejectsCallerOverride() {
        RecordingStore store = new RecordingStore();
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "USER_DOC", 1, "{userCode}-{seq:2}",
                ResetCycle.NEVER, ZoneOffset.UTC, 1, 1, null, Set.of("userCode"), true);
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(1, false),
                store, Clock.fixed(NOW, ZoneOffset.UTC),
                DocumentNumberTransactionExecutor.passthrough(),
                (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.REJECT,
                        GapPolicy.ALLOW_WITH_AUDIT, true),
                NumberingQuotaGuard.unlimited(),
                actorId -> "U001");

        GeneratedNumber generated = service.generateAndBind(new GenerateNumberCommand(
                "USER_DOC", "user-code-1", "document", "doc-1",
                java.util.Map.of("userCode", "forged"),
                new Invocation("REST", "alice", "trace-1")));

        assertEquals("U001-01", generated.value());
    }

    @Test
    void resolvesTrustedTenantAndOrganizationAttributes() {
        RecordingStore store = new RecordingStore();
        DocumentNumberRule rule = new DocumentNumberRule(
                "42", "ORG_DOC", 1, "{tenantCode}-{organizationCode}-{seq:2}",
                ResetCycle.NEVER, ZoneOffset.UTC, 1, 1, null,
                Set.of("tenantCode", "organizationCode"), true);
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "42", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(1, false),
                store, Clock.fixed(NOW, ZoneOffset.UTC), DocumentNumberTransactionExecutor.passthrough(),
                (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.REJECT, GapPolicy.ALLOW_WITH_AUDIT, true),
                NumberingQuotaGuard.unlimited(),
                (tenantId, actorId, requested) -> java.util.Map.of(
                        "tenantCode", "TENANT_A", "organizationCode", "ORG_01"));

        GeneratedNumber generated = service.generateAndBind(new GenerateNumberCommand(
                "ORG_DOC", "org-code-1", "document", "doc-1",
                java.util.Map.of("organizationCode", "FORGED"),
                new Invocation("REST", "alice", "trace-1")));

        assertEquals("TENANT_A-ORG_01-01", generated.value());
    }

    @Test
    void replacesBoundNumberAndKeepsBusinessIdentity() {
        RecordingStore store = new RecordingStore();
        store.tenantId = "tenant-a";
        store.status = AllocationStatus.BOUND;
        store.generated = new GeneratedNumber(7, "PO-OLD", 41, "20260827", "", 2);
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "PO", 3, "PO-{date:yyyyMMdd}-{seq:4}",
                ResetCycle.DAY, ZoneOffset.UTC, 1, 1, null, Set.of(), true);
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(42, false),
                store, Clock.fixed(NOW, ZoneOffset.UTC),
                DocumentNumberTransactionExecutor.passthrough());

        GeneratedNumber replacement = service.replace(new ReplaceNumberCommand(
                7, "PO", "replace-1", "format correction", null));

        assertEquals(8, replacement.allocationId());
        assertEquals("PO-20260827-0042", replacement.value());
        assertEquals(7, store.linkedOriginalId);
        assertEquals(8, store.linkedReplacementId);
        assertEquals(AllocationStatus.BOUND, store.status);
    }

    @Test
    void reusesOnlyReleasedNumberWhenRuleExplicitlyAllowsIt() {
        RecordingStore store = new RecordingStore();
        store.recycled = new GeneratedNumber(5, "PO-20260827-0003", 3, "20260827", "", 3);
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "PO", 3, "PO-{date:yyyyMMdd}-{seq:4}",
                ResetCycle.DAY, ZoneOffset.UTC, 1, 1, null, Set.of(), true);
        int[] allocations = {0};
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> {
                    allocations[0]++;
                    return new SequenceAllocation(99, false);
                }, store, Clock.fixed(NOW, ZoneOffset.UTC),
                DocumentNumberTransactionExecutor.passthrough(),
                (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.REJECT,
                        GapPolicy.REUSE_RELEASED, true));

        GeneratedNumber result = service.generateAndBind(new GenerateNumberCommand(
                "PO", "generate-1", "purchase_order", "po-2", null));

        assertEquals(store.recycled, result);
        assertEquals(0, allocations[0]);
    }

    @Test
    void retriesAutomaticGenerationAfterNumberCollision() {
        RecordingStore store = new RecordingStore();
        store.duplicateFailures = 1;
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "PO", 3, "PO-{seq:4}", ResetCycle.NEVER,
                ZoneOffset.UTC, 1, 1, null, Set.of(), true);
        long[] sequence = {0};
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(++sequence[0], false),
                store, Clock.fixed(NOW, ZoneOffset.UTC), DocumentNumberTransactionExecutor.passthrough(),
                (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.RETRY_GENERATION,
                        GapPolicy.ALLOW_WITH_AUDIT, true));

        GeneratedNumber result = service.generateAndBind(new GenerateNumberCommand(
                "PO", "generate-retry", "purchase_order", "po-3", null));

        assertEquals("PO-0002", result.value());
        assertEquals(2, sequence[0]);
    }

    @Test
    void consumesQuotaOnceAndDoesNotChargeIdempotentReplay() {
        RecordingStore store = new RecordingStore();
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-a", "PO", 1, "PO-{seq:4}", ResetCycle.NEVER,
                ZoneOffset.UTC, 1, 1, null, Set.of(), true);
        int[] charges = {0};
        NumberingQuotaGuard quota = new NumberingQuotaGuard() {
            @Override public void assertCanCreateRule(String tenantId, String ruleCode, Instant now) { }
            @Override public void consumeAllocation(String tenantId, Instant now) { charges[0]++; }
        };
        DefaultNumberingService service = new DefaultNumberingService(
                () -> "tenant-a", (tenantId, ruleCode) -> rule,
                (scope, requestId, initial, step, max) -> new SequenceAllocation(1, false),
                store, Clock.fixed(NOW, ZoneOffset.UTC), DocumentNumberTransactionExecutor.passthrough(),
                (tenantId, ruleCode) -> new RuntimeNumberingPolicy(
                        EncodingMode.AUTO, DuplicatePolicy.REJECT, GapPolicy.ALLOW_WITH_AUDIT, true),
                quota);
        var command = new GenerateNumberCommand(
                "PO", "quota-idempotent", "purchase_order", "po-4", null);

        GeneratedNumber first = service.generateAndBind(command);
        GeneratedNumber replay = service.generateAndBind(command);

        assertEquals(first, replay);
        assertEquals(1, charges[0]);
    }

    private static final class RecordingStore implements DocumentNumberAllocationStore {
        private GeneratedNumber generated;
        private AllocationStatus status;
        private String tenantId;
        private long linkedOriginalId;
        private long linkedReplacementId;
        private GeneratedNumber recycled;
        private int duplicateFailures;
        private String lastRequestId;

        @Override
        public Optional<GeneratedNumber> findByRequest(
                String tenantId, String ruleCode, String requestId, String requestFingerprint) {
            return requestId.equals(lastRequestId) ? Optional.ofNullable(generated) : Optional.empty();
        }

        @Override
        public GeneratedNumber save(
                String tenantId, String ruleCode, String requestId, String requestFingerprint,
                String businessType, String businessId, GeneratedNumber generated,
                Invocation invocation,
                DuplicatePolicy duplicatePolicy,
                AllocationStatus status, Instant expiresAt, Instant now) {
            if (duplicateFailures-- > 0) {
                throw new DuplicateNumberException("collision", null);
            }
            this.tenantId = tenantId;
            this.lastRequestId = requestId;
            this.status = status;
            long id = this.generated == null ? 7 : 8;
            this.generated = new GeneratedNumber(id, generated.value(), generated.sequence(),
                    generated.periodKey(), generated.partitionKey(), generated.ruleVersion());
            return this.generated;
        }

        @Override
        public GeneratedNumber bind(
                String tenantId, long allocationId, String businessType, String businessId,
                String requestId, String requestFingerprint, Instant now) {
            assertEquals(this.tenantId, tenantId);
            assertEquals(AllocationStatus.RESERVED, status);
            status = AllocationStatus.BOUND;
            return generated;
        }

        @Override
        public void transition(
                String tenantId, long allocationId, AllocationStatus expected,
                AllocationStatus target, String reason, String requestId,
                String requestFingerprint, Instant now) {
            assertEquals(this.tenantId, tenantId);
            assertEquals(expected, status);
            status = target;
        }

        @Override
        public int expireDueReservations(String tenantId, Instant now, int batchSize) {
            assertEquals(this.tenantId, tenantId);
            if (status == AllocationStatus.RESERVED) {
                status = AllocationStatus.EXPIRED;
                return 1;
            }
            return 0;
        }

        @Override
        public Optional<GeneratedNumber> claimReleased(
                String tenantId, String ruleCode, String periodKey, String partitionKey,
                String requestId, String requestFingerprint, String businessType,
                String businessId, Invocation invocation, Instant now) {
            return Optional.ofNullable(recycled);
        }

        @Override
        public Optional<GeneratedNumber> findReplacementByRequest(
                String tenantId, long originalAllocationId, String requestId,
                String requestFingerprint) {
            return Optional.empty();
        }

        @Override
        public ReplacementSource voidForReplacement(
                String tenantId, long originalAllocationId, String reason, String requestId,
                String requestFingerprint, Instant now) {
            assertEquals(AllocationStatus.BOUND, status);
            status = AllocationStatus.VOIDED;
            return new ReplacementSource("purchase_order", "po-1");
        }

        @Override
        public void linkReplacement(
                String tenantId, long originalAllocationId, long replacementAllocationId,
                String reason, String requestId, String requestFingerprint, Instant now) {
            linkedOriginalId = originalAllocationId;
            linkedReplacementId = replacementAllocationId;
        }
    }
}
