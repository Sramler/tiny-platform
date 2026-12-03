package com.tiny.platform.accesscontrol.application.pbac;

/** Current authoritative publication epoch for invalidation signals, never an authorization decision. */
@FunctionalInterface
public interface PolicyEpochReader {
    /** Zero means the policy stream has not been initialized; missing/unavailable authority must fail. */
    long currentPolicyEpoch();
}
