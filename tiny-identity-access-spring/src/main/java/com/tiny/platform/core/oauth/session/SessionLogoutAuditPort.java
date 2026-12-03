package com.tiny.platform.core.oauth.session;

import jakarta.servlet.http.HttpServletRequest;

/** Authentication audit event emitted during a server-side logout. */
public interface SessionLogoutAuditPort {
    void recordLogout(String username, Long userId, HttpServletRequest request);
}
