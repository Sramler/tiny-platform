package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.GeneratedNumber;
import com.tiny.platform.numbering.api.NumberingFacade.Invocation;
import com.tiny.platform.numbering.api.DuplicatePolicy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClusterReservationExpiryProcessorTest {
    private static final Instant NOW = Instant.parse("2026-08-29T00:00:00Z");

    @Test
    void completesClaimedTenantAndUsesImmediateRescanForFullBatch() {
        RecordingLeaseStore leases = new RecordingLeaseStore();
        var expiry = new ReservationExpiryService(new ExpiryStore(200), Clock.fixed(NOW, ZoneOffset.UTC));
        var processor = new ClusterReservationExpiryProcessor(
                leases, expiry, Clock.fixed(NOW, ZoneOffset.UTC), 200);

        assertTrue(processor.processOneTenant());
        assertEquals(NOW, leases.nextScanAt);
        assertEquals("tenant-a", leases.completed.tenantId());
    }

    private static final class RecordingLeaseStore implements ReservationExpiryTenantLeaseStore {
        private boolean claimed;
        private ReservationExpiryTenantLease completed;
        private Instant nextScanAt;

        @Override
        public Optional<ReservationExpiryTenantLease> claim(Instant now, Instant leaseUntil) {
            if (claimed) return Optional.empty();
            claimed = true;
            return Optional.of(new ReservationExpiryTenantLease("tenant-a", 1));
        }

        @Override
        public void complete(ReservationExpiryTenantLease lease, Instant nextScanAt, Instant now) {
            this.completed = lease;
            this.nextScanAt = nextScanAt;
        }

        @Override
        public void fail(ReservationExpiryTenantLease lease, String error, Instant nextScanAt, Instant now) {
            throw new AssertionError(error);
        }
    }

    private static final class ExpiryStore implements DocumentNumberAllocationStore {
        private final int expired;
        private ExpiryStore(int expired) { this.expired = expired; }
        @Override public Optional<GeneratedNumber> findByRequest(String a, String b, String c, String d) { return Optional.empty(); }
        @Override public GeneratedNumber save(String a, String b, String c, String d, String e, String f,
                GeneratedNumber g, Invocation h, DuplicatePolicy i, AllocationStatus j,
                Instant k, Instant l) { throw new UnsupportedOperationException(); }
        @Override public GeneratedNumber bind(String a, long b, String c, String d, String e, String f, Instant g) { throw new UnsupportedOperationException(); }
        @Override public void transition(String a, long b, AllocationStatus c, AllocationStatus d,
                String e, String f, String g, Instant h) { throw new UnsupportedOperationException(); }
        @Override public int expireDueReservations(String tenantId, Instant now, int batchSize) {
            assertEquals("tenant-a", tenantId);
            assertEquals(200, batchSize);
            return expired;
        }
        @Override public Optional<GeneratedNumber> findReplacementByRequest(String a, long b, String c, String d) { return Optional.empty(); }
        @Override public ReplacementSource voidForReplacement(String a, long b, String c, String d, String e, Instant f) { throw new UnsupportedOperationException(); }
        @Override public void linkReplacement(String a, long b, long c, String d, String e, String f, Instant g) { throw new UnsupportedOperationException(); }
    }
}
