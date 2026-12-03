package com.tiny.platform.numbering.core;

public interface SequenceAllocator {

    SequenceAllocation next(
            SequenceScope scope,
            String requestId,
            long initialValue,
            int step,
            Long maxValue);
}
