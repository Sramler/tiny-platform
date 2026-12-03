package com.tiny.platform.infrastructure.auth.user.adapter;

import com.tiny.platform.identityaccess.application.port.IdentityScopeReader;
import com.tiny.platform.infrastructure.auth.user.domain.PlatformUserProfile;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class JpaIdentityScopeReader implements IdentityScopeReader {

    private static final String ACTIVE = "ACTIVE";
    private final TenantRepository tenants;
    private final TenantUserRepository memberships;
    private final PlatformUserProfileRepository platformProfiles;

    public JpaIdentityScopeReader(TenantRepository tenants, TenantUserRepository memberships,
                                  PlatformUserProfileRepository platformProfiles) {
        this.tenants = tenants;
        this.memberships = memberships;
        this.platformProfiles = platformProfiles;
    }

    @Override
    public Optional<String> findLoginBlockedTenantLifecycleStatus(Long tenantId) {
        Optional<String> result = tenants.findLoginBlockedLifecycleStatus(tenantId);
        return result == null ? Optional.empty() : result;
    }

    @Override
    public boolean hasActiveTenantMembership(Long tenantId, Long userId) {
        return memberships.existsByTenantIdAndUserIdAndStatus(tenantId, userId, ACTIVE);
    }

    @Override
    public boolean hasActivePlatformProfile(Long userId) {
        return platformProfiles.existsByUserIdAndStatus(userId, PlatformUserProfile.STATUS_ACTIVE);
    }
}
