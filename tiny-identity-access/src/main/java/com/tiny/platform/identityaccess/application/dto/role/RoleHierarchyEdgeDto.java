package com.tiny.platform.identityaccess.application.dto.role;

public record RoleHierarchyEdgeDto(
    Long childRoleId,
    Long parentRoleId
) {}
