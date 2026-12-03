package com.tiny.platform.numbering.core;

import java.util.Map;
import java.util.Set;

/** Resolves trusted host-owned attributes; callers cannot override returned values. */
@FunctionalInterface
public interface NumberingAttributeResolver {
    Map<String, String> resolve(String tenantId, String authenticatedActorId, Set<String> requestedAttributes);

    static NumberingAttributeResolver none() {
        return (tenantId, actorId, requested) -> Map.of();
    }
}
