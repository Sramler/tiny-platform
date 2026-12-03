package com.tiny.platform.numbering.starter;

import com.tiny.platform.numbering.core.ClusterReservationExpiryProcessor;
import org.springframework.scheduling.annotation.Scheduled;

public final class ReservationExpiryClusterWorker {
    private final ClusterReservationExpiryProcessor processor;

    public ReservationExpiryClusterWorker(ClusterReservationExpiryProcessor processor) {
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${tiny.numbering.expiry.poll-delay:5s}")
    public void expireDueReservations() {
        processor.processTenantBatch(50);
    }
}
