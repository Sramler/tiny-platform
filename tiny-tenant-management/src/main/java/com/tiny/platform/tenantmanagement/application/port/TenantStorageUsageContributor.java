package com.tiny.platform.tenantmanagement.application.port;

/** A context-owned retained storage contribution; missing sources and storage failures never mean zero. */
public interface TenantStorageUsageContributor {
    String EXPORT_ARTIFACT = "export-artifact";
    String contributionId();
    /** Called within the tenant-owned repeatable-read transaction, for an explicit positive tenant ID. */
    long retainedBytes(long tenantId);
}
