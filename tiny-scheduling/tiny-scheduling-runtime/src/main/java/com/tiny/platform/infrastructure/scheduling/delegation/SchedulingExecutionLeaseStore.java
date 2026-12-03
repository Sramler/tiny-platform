package com.tiny.platform.infrastructure.scheduling.delegation;

import java.time.Duration;
import java.util.UUID;

/** All operations join the caller's business transaction and hold the instance lease row to commit. */
public interface SchedulingExecutionLeaseStore {
    SchedulingExecutionLease claim(long instanceId, UUID delegationId, String workloadPrincipal,
            String workerId, String inputHash, Duration lifetime);
    SchedulingExecutionLease renew(SchedulingExecutionLease expected, Duration lifetime);
    void requireCurrent(SchedulingExecutionLease expected);
    void release(SchedulingExecutionLease expected);
}
