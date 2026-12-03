package com.tiny.platform.core.oauth.service;

// Owned by the reusable tiny-audit module.

import java.time.LocalDateTime;

/**
 * 认证审计分页查询条件。
 */
public record AuthenticationAuditQuery(
    Long tenantId,
    Long userId,
    String username,
    String eventType,
    Boolean success,
    LocalDateTime startTime,
    LocalDateTime endTime
) {
}
