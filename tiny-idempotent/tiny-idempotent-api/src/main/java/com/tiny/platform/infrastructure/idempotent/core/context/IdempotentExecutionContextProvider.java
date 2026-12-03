package com.tiny.platform.infrastructure.idempotent.core.context;

/**
 * Host port for resolving the already-authenticated actor and active tenant.
 * Implementations belong to the embedding application; the idempotent module
 * must not read OAuth security or tenant thread-locals directly.
 */
public interface IdempotentExecutionContextProvider {

    Long activeTenantId();

    String actorId();

    /** Historical key spellings to check for an authenticated, stable account. */
    default java.util.List<String> legacyActorIds() {
        return java.util.List.of();
    }

    static IdempotentExecutionContextProvider none() {
        return NoneHolder.INSTANCE;
    }

    final class NoneHolder {
        private static final IdempotentExecutionContextProvider INSTANCE = new IdempotentExecutionContextProvider() {
            @Override public Long activeTenantId() { return null; }
            @Override public String actorId() { return null; }
        };

        private NoneHolder() {
        }
    }
}
