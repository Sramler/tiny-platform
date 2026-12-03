package com.tiny.platform.infrastructure.scheduling.service;

/** Entry point used by scheduler-engine adapters without depending on an OAuth host service. */
public interface SchedulingChainExecutionPort {
    void executeChain(SchedulingExecutionContext executionContext);
}
