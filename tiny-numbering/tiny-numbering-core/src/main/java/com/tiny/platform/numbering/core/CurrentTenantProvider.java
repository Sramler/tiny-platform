package com.tiny.platform.numbering.core;

public interface CurrentTenantProvider {

    /** Returns the tenant id, or {@code null} for the platform-template scope. */
    String currentTenantId();

    default String requiredTenantId() {
        String tenantId = currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalStateException("numbering operation requires tenant scope");
        }
        return tenantId;
    }
}
