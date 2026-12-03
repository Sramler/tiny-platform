package com.tiny.platform.examples.mysql.domain;

/** Trusted caller scope plus an explicitly isolated synthetic dataset. */
public record DatasetIdentity(Long tenantId, String key) {
    public DatasetIdentity {
        if (tenantId != null && tenantId <= 0) {
            throw new IllegalArgumentException("Invalid tenant scope");
        }
        if (key == null || !key.matches("e2e_unload_[a-z0-9]{8,40}")) {
            throw new IllegalArgumentException("Dedicated dataset key required");
        }
    }
}
