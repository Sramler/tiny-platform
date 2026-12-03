package com.tiny.platform.identityaccess.application.dto.role;

public record RoleMutexRuleDto(
    Long leftRoleId,
    Long rightRoleId
) {}
