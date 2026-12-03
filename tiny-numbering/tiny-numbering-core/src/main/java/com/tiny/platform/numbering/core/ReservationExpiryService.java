package com.tiny.platform.numbering.core;

import java.time.Clock;
import java.util.Objects;

/**
 * Expires one tenant's reservations. Tenant enumeration remains an explicit
 * platform scheduling responsibility and is never inferred from request input.
 */
public final class ReservationExpiryService {

    private final DocumentNumberAllocationStore allocationStore;
    private final Clock clock;

    public ReservationExpiryService(DocumentNumberAllocationStore allocationStore, Clock clock) {
        this.allocationStore = Objects.requireNonNull(allocationStore, "allocationStore");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public int expireTenant(String tenantId, int batchSize) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("batchSize must be between 1 and 1000");
        }
        return allocationStore.expireDueReservations(tenantId, clock.instant(), batchSize);
    }
}
