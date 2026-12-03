package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.util.Optional;

public interface ReservationExpiryTenantLeaseStore {
    Optional<ReservationExpiryTenantLease> claim(Instant now, Instant leaseUntil);
    void complete(ReservationExpiryTenantLease lease, Instant nextScanAt, Instant now);
    void fail(ReservationExpiryTenantLease lease, String error, Instant nextScanAt, Instant now);
}
