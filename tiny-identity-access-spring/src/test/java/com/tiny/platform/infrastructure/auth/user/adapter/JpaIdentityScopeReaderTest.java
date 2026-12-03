package com.tiny.platform.infrastructure.auth.user.adapter;

import com.tiny.platform.infrastructure.auth.user.domain.PlatformUserProfile;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JpaIdentityScopeReaderTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final TenantUserRepository memberships = mock(TenantUserRepository.class);
    private final PlatformUserProfileRepository profiles = mock(PlatformUserProfileRepository.class);
    private final JpaIdentityScopeReader reader = new JpaIdentityScopeReader(tenants, memberships, profiles);

    @Test
    void checksBlockedTenantLifecycleWithoutReplacingItWithMembership() {
        when(tenants.findLoginBlockedLifecycleStatus(7L)).thenReturn(Optional.of("SUSPENDED"));
        assertThat(reader.findLoginBlockedTenantLifecycleStatus(7L)).contains("SUSPENDED");
        verify(tenants).findLoginBlockedLifecycleStatus(7L);
    }

    @Test
    void requiresActiveMembershipAndPlatformProfile() {
        when(memberships.existsByTenantIdAndUserIdAndStatus(7L, 9L, "ACTIVE")).thenReturn(true);
        when(profiles.existsByUserIdAndStatus(9L, PlatformUserProfile.STATUS_ACTIVE)).thenReturn(true);
        assertThat(reader.hasActiveTenantMembership(7L, 9L)).isTrue();
        assertThat(reader.hasActivePlatformProfile(9L)).isTrue();
        verify(memberships).existsByTenantIdAndUserIdAndStatus(7L, 9L, "ACTIVE");
        verify(profiles).existsByUserIdAndStatus(9L, PlatformUserProfile.STATUS_ACTIVE);
    }
}
