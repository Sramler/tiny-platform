package com.tiny.platform.identityaccess.application.port;

import java.util.Map;
import java.util.Set;

/**
 * Outbound port used by identity/access use cases to read effective permission grants.
 * Persistence and SQL details belong to the host adapter.
 */
public interface PermissionGrantReader {

    Set<String> findPermissionCodesByRoleIds(Set<Long> roleIds, Long tenantId);

    Set<String> findEnabledPermissionCodesByRoleIds(Set<Long> roleIds, Long tenantId);

    Map<String, Boolean> findEnabledFlagsByPermissionCodes(Set<String> permissionCodes, Long tenantId);
}
