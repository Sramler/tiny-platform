package com.tiny.platform.infrastructure.scheduling.delegation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable fencing capability. A routing worker ID alone is never an execution capability. */
public record SchedulingExecutionLease(long instanceId, UUID delegationId, String workloadPrincipal,
        String workerId, long epoch, Instant validUntil, String inputHash) {
    public SchedulingExecutionLease {
        if (instanceId <= 0 || epoch <= 0) throw new IllegalArgumentException("Positive instance and lease epoch required");
        Objects.requireNonNull(delegationId);
        Objects.requireNonNull(validUntil);
        if (workloadPrincipal == null || workloadPrincipal.isBlank() || workerId == null || workerId.isBlank())
            throw new IllegalArgumentException("Registered workload and routing worker required");
        if (inputHash == null || !inputHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Canonical SHA-256 input hash required");
    }
    public void requireCurrent(SchedulingExecutionLease actual, Instant now) {
        if (actual==null || instanceId!=actual.instanceId || !delegationId.equals(actual.delegationId)
                || !workloadPrincipal.equals(actual.workloadPrincipal) || !workerId.equals(actual.workerId)
                || epoch!=actual.epoch || !inputHash.equals(actual.inputHash)
                || validUntil.isAfter(actual.validUntil) || !now.isBefore(validUntil) || !now.isBefore(actual.validUntil))
            throw new SecurityException("Execution lease has expired or was superseded");
    }
}
