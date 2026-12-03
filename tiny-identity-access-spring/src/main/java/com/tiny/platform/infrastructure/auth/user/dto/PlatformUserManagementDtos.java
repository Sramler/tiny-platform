package com.tiny.platform.infrastructure.auth.user.dto;

import java.time.LocalDateTime;
import java.util.List;

public final class PlatformUserManagementDtos {

    private PlatformUserManagementDtos() {
    }

    public record PlatformUserCreateDto(
        Long userId,
        String displayName,
        String status
    ) {
    }

    public record PlatformUserListItemDto(
        Long userId,
        String username,
        String nickname,
        String displayName,
        boolean userEnabled,
        boolean builtin,
        String platformStatus,
        boolean hasPlatformRoleAssignment,
        LocalDateTime updatedAt,
        String revision
    ) {
    }

    public record PlatformUserBatchDeleteCommand(java.util.UUID commandId, List<PlatformUserDeleteTarget> targets) { }
    public record PlatformUserDeleteTarget(Long userId, String expectedRevision) { }

    public record PlatformUserDetailDto(
        Long userId,
        String username,
        String nickname,
        String displayName,
        String email,
        String phone,
        boolean userEnabled,
        boolean builtin,
        boolean accountNonExpired,
        boolean accountNonLocked,
        boolean credentialsNonExpired,
        String platformStatus,
        boolean hasPlatformRoleAssignment,
        LocalDateTime lastLoginAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
    ) {
    }

    public record PlatformUserRoleDto(
        Long roleId,
        String code,
        String name,
        String description,
        boolean enabled,
        boolean builtin
    ) {
    }
}
