package com.tiny.platform.identityaccess.application.port;

import java.util.Optional;

/** Outbound identity port for tenant membership and platform-profile eligibility. */
public interface IdentityScopeReader {

    Optional<String> findLoginBlockedTenantLifecycleStatus(Long tenantId);

    boolean hasActiveTenantMembership(Long tenantId, Long userId);

    boolean hasActivePlatformProfile(Long userId);
}
