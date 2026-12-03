package com.tiny.platform.infrastructure.auth.audit.service;

/** Current-scope retention command; platform means platform records, never all tenants. */
public interface AuthorizationAuditRetention {
    int purge(int retentionDays);
}
