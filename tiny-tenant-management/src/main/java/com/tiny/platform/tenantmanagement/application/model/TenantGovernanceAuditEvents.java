package com.tiny.platform.tenantmanagement.application.model;

/** Stable tenant-governance event identifiers shared through the audit port. */
public final class TenantGovernanceAuditEvents {

    public static final String TENANT_CREATE = "TENANT_CREATE";
    public static final String TENANT_UPDATE = "TENANT_UPDATE";
    public static final String TENANT_FREEZE = "TENANT_FREEZE";
    public static final String TENANT_UNFREEZE = "TENANT_UNFREEZE";
    public static final String TENANT_DECOMMISSION = "TENANT_DECOMMISSION";
    public static final String TENANT_DELETE = "TENANT_DELETE";
    public static final String PLATFORM_TEMPLATE_INITIALIZE = "PLATFORM_TEMPLATE_INITIALIZE";
    public static final String PLATFORM_TEMPLATE_DIFF = "PLATFORM_TEMPLATE_DIFF";

    private TenantGovernanceAuditEvents() {}
}
