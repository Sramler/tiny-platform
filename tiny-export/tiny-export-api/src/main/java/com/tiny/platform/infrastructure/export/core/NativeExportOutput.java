package com.tiny.platform.infrastructure.export.core;

import java.time.Instant;
import java.util.Objects;

/** Bounded, cancellable network transport. Implementations must use readiness-driven writes, never blocking socket writes. */
public interface NativeExportOutput {
    record Checkpoint(Instant checkedAt,Instant outputUntil,int maximumBytes) {
        public Checkpoint {
            Objects.requireNonNull(checkedAt);Objects.requireNonNull(outputUntil);
            if(!checkedAt.isBefore(outputUntil)||outputUntil.isAfter(checkedAt.plusSeconds(5))||maximumBytes<1||maximumBytes>1_048_576)
                throw new IllegalArgumentException("Bounded live output checkpoint required");
        }
    }
    /** Fixed when the response certificate is issued. It cannot be extended by subsequent checkpoints. */
    Instant finalOutputUntil();
    /** Returns only after the bounded frame has drained or cancellation/deadline failure. No database transaction may remain active. */
    void write(byte[] frame,Checkpoint checkpoint)throws Exception;
    void finish()throws Exception;
    void cancel(Throwable cause);
}
