package com.tiny.platform.tenantmanagement.application;

/** Tenant lifecycle write guard shared with supporting capabilities. */
public interface TenantWriteGuard {
    void assertNotFrozenForWrite(String module, String operation);
    boolean isFrozen(Long tenantId);
}
