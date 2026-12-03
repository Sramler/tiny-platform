package com.tiny.platform.infrastructure.idempotent.core.repository;

/** Optional governance policy evaluated before an idempotent key is accepted. */
@FunctionalInterface
public interface IdempotentBlacklistPolicy {
    boolean isBlacklisted(String fullKey);
}
