package com.tiny.platform.identityaccess.application.dto.role;

public record RoleCardinalityRuleDto(
    Long roleId,
    String scopeType,
    Integer maxAssignments
) {}
