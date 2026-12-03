package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserCreateDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserListItemDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserRoleDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

public interface PlatformUserManagementService {

    Page<PlatformUserListItemDto> list(String keyword, Boolean enabled, String status, Pageable pageable);

    Optional<PlatformUserDetailDto> get(Long userId);

    void create(PlatformUserCreateDto request);

    void updateStatus(Long userId, String status);

    void batchDelete(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand command);

    List<PlatformUserRoleDto> getRoles(Long userId);

    void changeRoles(Long userId, com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta);

    void precheckRoleChange(Long userId, com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta);

    boolean isPlatformUserActive(Long userId);
}
