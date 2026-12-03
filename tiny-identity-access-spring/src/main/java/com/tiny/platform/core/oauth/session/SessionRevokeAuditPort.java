package com.tiny.platform.core.oauth.session;

import jakarta.servlet.http.HttpServletRequest;

/** Audit event emitted after a server-side session is revoked. */
public interface SessionRevokeAuditPort {
    void recordSessionRevoke(String username, Long userId, String sessionId, HttpServletRequest request);
}
