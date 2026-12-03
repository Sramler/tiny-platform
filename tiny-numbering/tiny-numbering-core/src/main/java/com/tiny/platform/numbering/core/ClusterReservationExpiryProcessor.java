package com.tiny.platform.numbering.core;

import java.time.Clock;
import java.time.Duration;

public final class ClusterReservationExpiryProcessor {
    private final ReservationExpiryTenantLeaseStore leases;
    private final ReservationExpiryService expiry;
    private final Clock clock;
    private final int tenantBatchSize;

    public ClusterReservationExpiryProcessor(
            ReservationExpiryTenantLeaseStore leases, ReservationExpiryService expiry,
            Clock clock, int tenantBatchSize) {
        this.leases = leases;
        this.expiry = expiry;
        this.clock = clock;
        this.tenantBatchSize = tenantBatchSize;
    }

    public boolean processOneTenant() {
        var now = clock.instant();
        var claimed = leases.claim(now, now.plus(Duration.ofMinutes(2)));
        if (claimed.isEmpty()) return false;
        var lease = claimed.get();
        try {
            int expired = expiry.expireTenant(lease.tenantId(), tenantBatchSize);
            leases.complete(lease, expired == tenantBatchSize ? now : now.plusSeconds(30), clock.instant());
        } catch (RuntimeException exception) {
            String message = exception.getMessage();
            if (message == null) message = exception.getClass().getSimpleName();
            leases.fail(lease, message.substring(0, Math.min(500, message.length())),
                    now.plusSeconds(60), clock.instant());
        }
        return true;
    }

    public int processTenantBatch(int limit) {
        int processed = 0;
        while (processed < Math.max(1, Math.min(limit, 100)) && processOneTenant()) processed++;
        return processed;
    }
}
