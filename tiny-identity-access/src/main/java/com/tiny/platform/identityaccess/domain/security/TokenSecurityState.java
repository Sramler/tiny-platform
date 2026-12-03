package com.tiny.platform.identityaccess.domain.security;

import java.time.LocalDateTime;

/** Immutable forced-token-revocation state owned by Identity & Access. */
public record TokenSecurityState(
        Long userId, Long tenantId, String scopeType, Long scopeId,
        String tokenSecurityVersion, LocalDateTime tokenNotBefore,
        long globalTokenVersion, long scopeTokenVersion) {
}
