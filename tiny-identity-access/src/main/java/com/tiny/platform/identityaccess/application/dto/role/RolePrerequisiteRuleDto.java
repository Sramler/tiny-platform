package com.tiny.platform.identityaccess.application.dto.role;

public record RolePrerequisiteRuleDto(
    Long roleId,
    Long requiredRoleId
) {}
