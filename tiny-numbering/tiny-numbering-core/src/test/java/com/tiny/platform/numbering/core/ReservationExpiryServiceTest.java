package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.GeneratedNumber;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReservationExpiryServiceTest {

    @Test
    void expiresOnlyTheExplicitTenantInBoundedBatches() {
        Instant now = Instant.parse("2026-08-27T10:00:00Z");
        RecordingStore store = new RecordingStore();
        ReservationExpiryService service = new ReservationExpiryService(
                store, Clock.fixed(now, ZoneOffset.UTC));

        assertEquals(2, service.expireTenant("tenant-a", 100));
        assertEquals("tenant-a", store.tenantId);
        assertEquals(now, store.now);
        assertEquals(100, store.batchSize);
        assertThrows(IllegalArgumentException.class, () -> service.expireTenant("", 100));
        assertThrows(IllegalArgumentException.class, () -> service.expireTenant("tenant-a", 1001));
    }

    private static final class RecordingStore implements DocumentNumberAllocationStore {
        private String tenantId;
        private Instant now;
        private int batchSize;

        @Override
        public int expireDueReservations(String tenantId, Instant now, int batchSize) {
            this.tenantId = tenantId;
            this.now = now;
            this.batchSize = batchSize;
            return 2;
        }

        @Override
        public Optional<GeneratedNumber> findByRequest(
                String tenantId, String ruleCode, String requestId, String requestFingerprint) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedNumber save(
                String tenantId, String ruleCode, String requestId, String requestFingerprint,
                String businessType, String businessId, GeneratedNumber generated,
                com.tiny.platform.numbering.api.NumberingFacade.Invocation invocation,
                com.tiny.platform.numbering.api.DuplicatePolicy duplicatePolicy,
                AllocationStatus status, Instant expiresAt, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedNumber bind(
                String tenantId, long allocationId, String businessType, String businessId,
                String requestId, String requestFingerprint, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void transition(
                String tenantId, long allocationId, AllocationStatus expected,
                AllocationStatus target, String reason, String requestId,
                String requestFingerprint, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<GeneratedNumber> findReplacementByRequest(
                String tenantId, long originalAllocationId, String requestId,
                String requestFingerprint) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReplacementSource voidForReplacement(
                String tenantId, long originalAllocationId, String reason, String requestId,
                String requestFingerprint, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void linkReplacement(
                String tenantId, long originalAllocationId, long replacementAllocationId,
                String reason, String requestId, String requestFingerprint, Instant now) {
            throw new UnsupportedOperationException();
        }
    }
}
