package com.tiny.platform.infrastructure.scheduling.service;

/** Recovery only projects an existing, currently valid original automatic consent. */
public interface ScheduleRecoveryAuthority {
    final class ProjectionFailure extends RuntimeException {
        public ProjectionFailure(Throwable cause) { super("Missing schedule projection failed", cause); }
    }
    record Definition(long chainId, Long tenantId, String cron, String timezone,
                      Integer fixedRateSeconds, String misfireStrategy) {
        public Definition {
            if (chainId <= 0 || tenantId != null && tenantId <= 0)
                throw new IllegalArgumentException("Exact schedule owner required");
        }
    }
    /** Owns a complete transaction; projection runs only after its successful commit. */
    void recover(Definition expected, Runnable missingProjection);
    /** Reconciliation retains current business/source locks until its transaction completes. */
    void requireCurrent(Definition expected);
}
