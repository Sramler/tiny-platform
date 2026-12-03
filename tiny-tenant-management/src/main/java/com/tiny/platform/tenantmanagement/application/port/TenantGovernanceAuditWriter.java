package com.tiny.platform.tenantmanagement.application.port;

/** Writes tenant-governance audit events without exposing audit persistence internals. */
public interface TenantGovernanceAuditWriter {

    void write(AuditEvent event);

    record AuditEvent(
        String eventType,
        Long tenantId,
        Long targetUserId,
        Long roleId,
        String scopeType,
        Long scopeId,
        String module,
        String resourcePermission,
        String eventDetail,
        String result,
        String resultReason
    ) {}
}
