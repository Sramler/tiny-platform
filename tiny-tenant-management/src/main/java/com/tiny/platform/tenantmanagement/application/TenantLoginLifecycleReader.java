package com.tiny.platform.tenantmanagement.application;

import java.util.Optional;

/** Read-only tenant lifecycle gate used by authenticated session management. */
public interface TenantLoginLifecycleReader {
    Optional<String> findLoginBlockedLifecycleStatus(Long tenantId);
}
