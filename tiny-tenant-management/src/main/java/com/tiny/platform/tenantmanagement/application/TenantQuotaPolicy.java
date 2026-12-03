package com.tiny.platform.tenantmanagement.application;

/** Tenant quota checks exposed to collaborating host capabilities. */
public interface TenantQuotaPolicy {
    void validateQuotaSettingsForCreate(Integer maxUsers, Integer maxStorageGb);
    void validateQuotaSettingsForUpdate(Integer maxUsers, Integer maxStorageGb);
    void assertCanCreateUsers(Long tenantId, int increment, String operation);
    void assertMaxUsersNotBelowCurrentUsage(Long tenantId, Integer newMaxUsers);
    void assertStorageQuotaAvailable(Long tenantId, long additionalBytes, String operation);
    void assertMaxStorageNotBelowCurrentUsage(Long tenantId, Integer newMaxStorageGb);
    long resolveUsedStorageBytes(Long tenantId);
}
