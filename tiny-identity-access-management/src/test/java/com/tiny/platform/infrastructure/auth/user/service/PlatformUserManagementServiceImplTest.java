package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.infrastructure.auth.user.domain.PlatformUserProfile;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserCreateDto;
import com.tiny.platform.identityaccess.domain.role.PlatformRoleGovernanceCodes;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.role.service.RoleAssignmentSyncService;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserDetailProjection;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserListProjection;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformUserManagementServiceImplTest {

    private PlatformUserProfileRepository platformUserProfileRepository;
    private UserRepository userRepository;
    private RoleRepository roleRepository;
    private RoleAssignmentSyncService roleAssignmentSyncService;
    private PlatformUserManagementServiceImpl service;

    @BeforeEach
    void setUp() {
        platformUserProfileRepository = mock(PlatformUserProfileRepository.class);
        userRepository = mock(UserRepository.class);
        roleRepository = mock(RoleRepository.class);
        roleAssignmentSyncService = mock(RoleAssignmentSyncService.class);
        service = new PlatformUserManagementServiceImpl(
            platformUserProfileRepository,
            mock(com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations.class),
            roleAssignmentSyncService, mock(com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries.class), mock(com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges.class)
        );
    }





    @Test
    void isPlatformUserActive_shouldDelegateToRepository() {
        when(platformUserProfileRepository.existsByUserIdAndStatus(9L, PlatformUserProfile.STATUS_ACTIVE)).thenReturn(true);

        assertThat(service.isPlatformUserActive(9L)).isTrue();
    }





}
