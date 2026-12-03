package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import java.util.Optional;

/** Empty delegates to the legacy all-success CHAIN semantics. */
public interface ChainDependencyOverride {
    Optional<Boolean> ready(SchedulingTaskInstance instance);
    Optional<Boolean> unreachable(SchedulingTaskInstance instance);
}
