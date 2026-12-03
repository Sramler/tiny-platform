package com.tiny.platform.infrastructure.auth.user.service;


import com.tiny.platform.infrastructure.auth.user.domain.PlatformUserProfile;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserCreateDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserListItemDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserRoleDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleAssignmentSyncService;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;


@Service
public class PlatformUserManagementServiceImpl implements PlatformUserManagementService {

    private final com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries queries;
    private final PlatformUserProfileRepository platformUserProfileRepository;
    private final com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations mutations;
    private final com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges roleChanges;
    private final RoleAssignmentSyncService roleAssignmentSyncService;

    public PlatformUserManagementServiceImpl(PlatformUserProfileRepository platformUserProfileRepository,
                                             com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations mutations,
                                             RoleAssignmentSyncService roleAssignmentSyncService,
                                             com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries queries,
                                             com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges roleChanges) {
        this.queries = java.util.Objects.requireNonNull(queries);
        this.platformUserProfileRepository = platformUserProfileRepository;
        this.mutations = java.util.Objects.requireNonNull(mutations);
        this.roleChanges = java.util.Objects.requireNonNull(roleChanges);
        this.roleAssignmentSyncService = roleAssignmentSyncService;
    }

    @Override
    public Page<PlatformUserListItemDto> list(String keyword, Boolean enabled, String status, Pageable pageable) {
        return queries.list(keyword,enabled,status,pageable);
    }

    @Override
    public Optional<PlatformUserDetailDto> get(Long userId) {
        return queries.get(userId);
    }

    @Override
    public void create(PlatformUserCreateDto request) {
        if(request==null || request.userId()==null)throw BusinessException.validationError("必须提供 userId");
        mutations.create(request.userId(),request.displayName(),request.status());
    }

    @Override
    public void updateStatus(Long userId,String status) {
        if(userId==null)throw BusinessException.validationError("必须提供 userId");
        mutations.changeStatus(userId,status);
    }

    @Override
    public void batchDelete(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand command) { mutations.batchDelete(command); }

    @Override
    public List<PlatformUserRoleDto> getRoles(Long userId) {
        return queries.roles(userId);
    }

    @Override
    public void changeRoles(Long userId,com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta) {
        if(userId==null || userId<=0)throw BusinessException.validationError("无效的平台用户");
        roleChanges.execute(userId,delta,false,observedAt->roleAssignmentSyncService.applyUserPlatformRoleChanges(userId,delta,observedAt));
    }

    @Override
    public void precheckRoleChange(Long userId,com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta) {
        if(userId==null || userId<=0)throw BusinessException.validationError("无效的平台用户");
        roleChanges.execute(userId,delta,true,observedAt->roleAssignmentSyncService.precheckUserPlatformRoleChanges(userId,delta,observedAt));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPlatformUserActive(Long userId) {
        if (userId == null || userId <= 0) {
            return false;
        }
        return platformUserProfileRepository.existsByUserIdAndStatus(userId, PlatformUserProfile.STATUS_ACTIVE);
    }

}
