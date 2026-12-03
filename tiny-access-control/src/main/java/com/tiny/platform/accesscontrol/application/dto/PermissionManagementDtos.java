package com.tiny.platform.accesscontrol.application.dto;

import java.time.LocalDateTime;
import java.util.List;

public final class PermissionManagementDtos {

    private PermissionManagementDtos() {
    }

    public record PermissionRoleBindingDto(
        Long roleId,
        String roleCode,
        String roleName
    ) {
    }

    public record PermissionListItemDto(
        Long id,
        String permissionCode,
        String permissionName,
        String moduleCode,
        boolean enabled,
        LocalDateTime updatedAt
    ) {
    }

    public record PermissionDetailDto(
        Long id,
        String permissionCode,
        String permissionName,
        String moduleCode,
        boolean enabled,
        LocalDateTime updatedAt
    ) {
    }
}
