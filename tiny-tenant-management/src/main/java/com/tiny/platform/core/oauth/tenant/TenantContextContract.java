package com.tiny.platform.core.oauth.tenant;

/**
 * Token/session contract for the active tenant and authorization scope.
 *
 * <p>The package is retained during migration for binary/source compatibility;
 * physical ownership now belongs to the Tenant Management context.</p>
 */
public final class TenantContextContract {
    public static final String ACTIVE_TENANT_ID_HEADER = "X-Active-Tenant-Id";
    public static final String TENANT_SOURCE_REQUEST_ATTRIBUTE = "tenantSource";
    public static final String SIGNAL_SOURCE_HEADER = "X-Permission-Signal-Source";
    public static final String ACTIVE_TENANT_ID_CLAIM = "activeTenantId";
    public static final String SESSION_ACTIVE_TENANT_ID_KEY = "AUTH_ACTIVE_TENANT_ID";
    public static final String ACTIVE_SCOPE_TYPE_CLAIM = "activeScopeType";
    public static final String ACTIVE_SCOPE_ID_CLAIM = "activeScopeId";
    public static final String SESSION_ACTIVE_SCOPE_TYPE_KEY = "AUTH_ACTIVE_SCOPE_TYPE";
    public static final String SESSION_ACTIVE_SCOPE_ID_KEY = "AUTH_ACTIVE_SCOPE_ID";
    public static final String SCOPE_TYPE_PLATFORM = "PLATFORM";
    public static final String SCOPE_TYPE_TENANT = "TENANT";
    public static final String SCOPE_TYPE_ORG = "ORG";
    public static final String SCOPE_TYPE_DEPT = "DEPT";
    public static final String SIGNAL_SOURCE_TEST = "TEST";
    public static final String SIGNAL_SOURCE_RUNTIME = "RUNTIME";
    public static final String ERROR_INVALID_ACTIVE_SCOPE = "invalid_active_scope";
    public static final String ERROR_ACTIVE_SCOPE_SWITCH_REQUIRES_SESSION_PRINCIPAL =
            "active_scope_switch_requires_session_principal";
    public static final String ERROR_BEARER_SUBJECT_USER_MISMATCH = "bearer_subject_user_mismatch";

    private TenantContextContract() {
    }
}
