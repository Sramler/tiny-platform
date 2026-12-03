package com.tiny.platform.infrastructure.scheduling.service;

/** Fixed execution semantics, not a configurable dictionary. */
public enum TaskRouteStrategy {
    FIRST, LAST, ROUND, RANDOM, CONSISTENT_HASH,
    LEAST_FREQUENTLY_USED, LEAST_RECENTLY_USED, FAILOVER, BUSYOVER
}
