package com.tiny.platform.core.oauth.security;

import com.tiny.platform.infrastructure.auth.role.service.EffectiveRoleResolutionService;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.identityaccess.application.port.IdentityScopeReader;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AuthUserResolutionServiceTest {
    @Test void stableIdLookupUsesTheCurrentNameAndExactScope() {
        var users = mock(UserRepository.class);
        var scopes = mock(IdentityScopeReader.class);
        var service = new AuthUserResolutionService(users, mock(EffectiveRoleResolutionService.class), scopes);
        var renamed = new User();
        renamed.setId(7L);
        renamed.setUsername("current-name");
        when(users.findById(7L)).thenReturn(Optional.of(renamed));
        when(scopes.hasActiveTenantMembership(3L, 7L)).thenReturn(true);

        assertThat(service.resolveUserRecordByIdInScope(7L, 3L, "TENANT")).contains(renamed);
        assertThat(service.resolveUserRecordByIdInScope(7L, 4L, "TENANT")).isEmpty();
        assertThat(service.resolveUserRecordByIdInScope(7L, null, "PLATFORM")).isEmpty();
        when(scopes.hasActivePlatformProfile(7L)).thenReturn(true);
        assertThat(service.resolveUserRecordByIdInScope(7L, null, "PLATFORM")).contains(renamed);
        assertThat(service.resolveUserRecordByIdInScope(7L, 3L, "PLATFORM")).isEmpty();
        when(scopes.findLoginBlockedTenantLifecycleStatus(3L)).thenReturn(Optional.of("FROZEN"));
        assertThat(service.resolveUserRecordByIdInScope(7L, 3L, "TENANT")).isEmpty();
        verify(users, never()).findAllByUsername(anyString());
    }

    @Test void platformIdentityDoesNotAcquireDefaultRoleDuringAuthentication(){
        var users=mock(UserRepository.class);var scopes=mock(IdentityScopeReader.class);var roles=mock(EffectiveRoleResolutionService.class);
        var user=new User();user.setId(7L);when(users.findAllByUsername("account7")).thenReturn(List.of(user));when(scopes.hasActivePlatformProfile(7L)).thenReturn(true);
        assertThat(new AuthUserResolutionService(users,roles,scopes).resolveUserRecordInPlatform("account7")).contains(user);verifyNoInteractions(roles);
    }
    @Test void missingPlatformProfileRejectsDespiteAnyRoleSource(){
        var users=mock(UserRepository.class);var scopes=mock(IdentityScopeReader.class);var roles=mock(EffectiveRoleResolutionService.class);
        var user=new User();user.setId(7L);when(users.findAllByUsername("account7")).thenReturn(List.of(user));
        assertThat(new AuthUserResolutionService(users,roles,scopes).resolveUserRecordInPlatform("account7")).isEmpty();verifyNoInteractions(roles);
    }
    @Test void ambiguousIdentityCannotBeAdoptedByPlatformProfile(){
        var users=mock(UserRepository.class);var scopes=mock(IdentityScopeReader.class);var roles=mock(EffectiveRoleResolutionService.class);
        when(users.findAllByUsername("account7")).thenReturn(List.of(new User(),new User()));
        assertThat(new AuthUserResolutionService(users,roles,scopes).resolveUserRecordInPlatform("account7")).isEmpty();verifyNoInteractions(scopes,roles);
    }
    @Test void unknownOrContradictoryScopeNeverFallsBackToTenant(){
        var users=mock(UserRepository.class);var scopes=mock(IdentityScopeReader.class);var roles=mock(EffectiveRoleResolutionService.class);var service=new AuthUserResolutionService(users,roles,scopes);
        for(String scope:new String[]{null,"DEPT","ORG","tenant"," TENANT"})assertThat(service.resolveUserInScope("account7",3L,scope)).isEmpty();
        assertThat(service.resolveUserInScope("account7",3L,"PLATFORM")).isEmpty();verifyNoInteractions(users,scopes,roles);
    }
    @Test void tenantResolutionUsesExactActiveMembership(){
        var users=mock(UserRepository.class);var scopes=mock(IdentityScopeReader.class);var roles=mock(EffectiveRoleResolutionService.class);var user=new User();user.setId(7L);
        when(scopes.findLoginBlockedTenantLifecycleStatus(3L)).thenReturn(Optional.empty());when(users.findAllByUsername("account7")).thenReturn(List.of(user));when(scopes.hasActiveTenantMembership(3L,7L)).thenReturn(true);
        assertThat(new AuthUserResolutionService(users,roles,scopes).resolveUserRecordInActiveTenant("account7",3L)).contains(user);verify(scopes).hasActiveTenantMembership(3L,7L);verifyNoInteractions(roles);
    }
}
