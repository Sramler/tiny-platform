package com.tiny.platform.tenantmanagement.application;
import com.tiny.platform.tenantmanagement.application.dto.TenantPermissionSummaryDto;
/** Independent aggregate read; basic tenant visibility does not imply this capability. */
public interface TenantAuthorizationSummaryQuery {
    TenantPermissionSummaryDto read(Long tenantId);
}
