package com.tiny.platform.tenantmanagement.application.port;

/**
 * Reads usage owned by other bounded contexts for tenant quota decisions.
 */
public interface TenantUsageReader {

    long countActiveUsers(Long tenantId);


    long sumRetainedContextStorageBytes(Long tenantId);
}
