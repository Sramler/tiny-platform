package com.tiny.platform.core.oauth.session;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.tiny.platform.core.oauth.model.SecurityUser;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class SessionAuditLogoutHandlerTest {
    @Test
    void closesSessionAndRecordsIdentityAudit() {
        UserSessionService sessions = mock(UserSessionService.class);
        SessionLogoutAuditPort audit = mock(SessionLogoutAuditPort.class);
        SessionAuditLogoutHandler handler = new SessionAuditLogoutHandler(sessions, audit);
        MockHttpServletRequest request = new MockHttpServletRequest();
        String sessionId = request.getSession().getId();
        SecurityUser principal = new SecurityUser(7L, 9L, "alice", "", List.of(), true, true, true, true);
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, List.of());

        handler.logout(request, null, authentication);

        verify(sessions).markLoggedOut(sessionId);
        verify(audit).recordLogout("alice", 7L, request);
    }
}
