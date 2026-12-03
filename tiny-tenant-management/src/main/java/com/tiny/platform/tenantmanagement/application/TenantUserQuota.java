package com.tiny.platform.tenantmanagement.application;

/** Capacity invariant shared by locked membership commands and quota queries; null means unlimited. */
public final class TenantUserQuota {
    private TenantUserQuota() {}

    public static boolean allows(Long maximum, long activeUsers, long additionalUsers) {
        if (activeUsers < 0 || additionalUsers < 0 || additionalUsers > Long.MAX_VALUE - activeUsers) return false;
        return maximum == null || maximum >= 0 && activeUsers <= maximum && additionalUsers <= maximum - activeUsers;
    }
}
