package com.tiny.platform.core.oauth.session;

import com.tiny.platform.tenantmanagement.application.TenantLoginLifecycleReader;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UserSessionServiceImplTest {

    private UserSessionRepository userSessionRepository;
    private SessionRevokeAuditPort authenticationAuditService;
    private TenantLoginLifecycleReader tenantRepository;
    private UserSessionServiceImpl userSessionService;

    @BeforeEach
    void setUp() {
        userSessionRepository = mock(UserSessionRepository.class);
        authenticationAuditService = mock(SessionRevokeAuditPort.class);
        tenantRepository = mock(TenantLoginLifecycleReader.class);
        userSessionService = new UserSessionServiceImpl(userSessionRepository, authenticationAuditService, tenantRepository);
    }

    @Test
    void registerOrTouch_shouldCreateNewActiveSession() {
        LocalDateTime now = LocalDateTime.now();
        UserSession inserted = session("sid-1",1L,9L);
        inserted.setLastSeenAt(now);
        when(tenantRepository.findLoginBlockedLifecycleStatus(9L)).thenReturn(Optional.empty());
        when(userSessionRepository.findBySessionId("sid-1")).thenReturn(Optional.empty(),Optional.of(inserted));

        UserSessionState state = userSessionService.registerOrTouch(new SessionTouchRequest(
            "sid-1",
            1L,
            9L,
            "alice",
            "LOCAL",
            "PASSWORD",
            "127.0.0.1",
            "Chrome",
            now,
            now.plusMinutes(30)
        ));

        assertThat(state).isEqualTo(UserSessionState.ACTIVE);
        verify(userSessionRepository).insertActiveSessionIfAbsent(argThat(session ->
            "sid-1".equals(session.getSessionId())
                && Long.valueOf(1L).equals(session.getUserId())
                && session.getLastSeenAt().equals(now)
                && session.getExpiresAt().equals(now.plusMinutes(30))
                && session.getStatus() == UserSessionState.ACTIVE
        ),any(LocalDateTime.class));
        verify(userSessionRepository,never()).save(any(UserSession.class));
    }

    @Test
    void registerOrTouch_shouldRespectRevocationAfterConcurrentRegistration() {
        when(tenantRepository.findLoginBlockedLifecycleStatus(9L)).thenReturn(Optional.empty());
        UserSession winner = new UserSession();
        winner.setSessionId("sid-race");
        winner.setUserId(1L);
        winner.setTenantId(9L);
        winner.setStatus(UserSessionState.REVOKED);
        winner.setLastSeenAt(LocalDateTime.now());
        when(userSessionRepository.findBySessionId("sid-race"))
            .thenReturn(Optional.empty(), Optional.of(winner));
        UserSessionState state = userSessionService.registerOrTouch(new SessionTouchRequest(
            "sid-race", 1L, 9L, "alice", "LOCAL", "MFA", "127.0.0.1", "Chrome",
            LocalDateTime.now(), LocalDateTime.now().plusMinutes(30)
        ));

        assertThat(state).isEqualTo(UserSessionState.REVOKED);
        var ordered = inOrder(userSessionRepository);
        ordered.verify(userSessionRepository).findBySessionId("sid-race");
        ordered.verify(userSessionRepository).insertActiveSessionIfAbsent(any(UserSession.class),any(LocalDateTime.class));
        ordered.verify(userSessionRepository).findBySessionId("sid-race");
        verify(userSessionRepository,never()).save(any(UserSession.class));
    }

    @Test
    void registerOrTouch_shouldRejectRevokedSession() {
        when(tenantRepository.findLoginBlockedLifecycleStatus(9L)).thenReturn(Optional.empty());
        UserSession session = new UserSession();
        session.setSessionId("sid-1");
        session.setUserId(1L);
        session.setTenantId(9L);
        session.setStatus(UserSessionState.REVOKED);
        when(userSessionRepository.findBySessionId("sid-1")).thenReturn(Optional.of(session));

        UserSessionState state = userSessionService.registerOrTouch(new SessionTouchRequest(
            "sid-1",
            1L,
            9L,
            "alice",
            "LOCAL",
            "PASSWORD",
            "127.0.0.1",
            "Chrome",
            LocalDateTime.now(),
            LocalDateTime.now().plusMinutes(30)
        ));

        assertThat(state).isEqualTo(UserSessionState.REVOKED);
        verify(userSessionRepository, never()).save(any(UserSession.class));
    }

    @Test
    void registerOrTouch_shouldNotCreateSessionWhenTenantLifecycleBlocked() {
        when(tenantRepository.findLoginBlockedLifecycleStatus(9L)).thenReturn(Optional.of("FROZEN"));
        when(userSessionRepository.findBySessionId("sid-1")).thenReturn(Optional.empty());

        UserSessionState state = userSessionService.registerOrTouch(new SessionTouchRequest(
            "sid-1",
            1L,
            9L,
            "alice",
            "LOCAL",
            "PASSWORD",
            "127.0.0.1",
            "Chrome",
            LocalDateTime.now(),
            LocalDateTime.now().plusMinutes(30)
        ));

        assertThat(state).isEqualTo(UserSessionState.ACTIVE);
        verify(userSessionRepository, never()).save(any(UserSession.class));
    }

    @Test
    void revokeOtherSessions_shouldSkipCurrentSessionAndAuditOthers() {
        UserSession current = new UserSession();
        current.setSessionId("sid-current");
        current.setUserId(1L);
        current.setTenantId(9L);
        current.setStatus(UserSessionState.ACTIVE);

        UserSession other = new UserSession();
        other.setSessionId("sid-other");
        other.setUserId(1L);
        other.setTenantId(9L);
        other.setStatus(UserSessionState.ACTIVE);

        when(userSessionRepository.findByUserIdAndTenantIdAndStatusOrderByActivityDesc(1L, 9L, UserSessionState.ACTIVE))
            .thenReturn(List.of(current, other));
        when(userSessionRepository.save(any(UserSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        int revokedCount = userSessionService.revokeOtherSessions(1L, 9L, "sid-current", "alice", null);

        assertThat(revokedCount).isEqualTo(1);
        verify(authenticationAuditService).recordSessionRevoke(eq("alice"), eq(1L), eq("sid-other"), eq(null));
        verify(authenticationAuditService, never()).recordSessionRevoke(eq("alice"), eq(1L), eq("sid-current"), eq(null));
    }
    @Test
    void platformSessionListUsesAnExactNullTenantInsteadOfReturningEmpty() {
        var current = session("platform-current", 1L, null);
        when(userSessionRepository.findByUserIdAndTenantIdAndStatusOrderByActivityDesc(1L, null, UserSessionState.ACTIVE))
            .thenReturn(List.of(current));
        var rows = userSessionService.listCurrentUserSessions(1L, null, "platform-current");
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().current()).isTrue();
        verify(userSessionRepository).findByUserIdAndTenantIdAndStatusOrderByActivityDesc(1L, null, UserSessionState.ACTIVE);
    }

    @Test
    void platformCanRevokeOnlyItsOwnPlatformSession() {
        var other = session("other", 1L, null);
        when(userSessionRepository.findBySessionId("other")).thenReturn(Optional.of(other));
        assertThat(userSessionService.revokeSession(1L, null, "other", "actor", null)).isTrue();
        assertThat(other.getStatus()).isEqualTo(UserSessionState.REVOKED);
        verify(authenticationAuditService).recordSessionRevoke("actor", 1L, "other", null);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1,9", "2,9", "2,NULL"})
    void platformCannotRevokeOtherUsersOrTenantSessions(long owner, String tenant) {
        var target = session("foreign", owner, "NULL".equals(tenant) ? null : Long.valueOf(tenant));
        when(userSessionRepository.findBySessionId("foreign")).thenReturn(Optional.of(target));
        assertThat(userSessionService.revokeSession(1L, null, "foreign", "actor", null)).isFalse();
        verify(userSessionRepository, never()).save(any());
        verifyNoInteractions(authenticationAuditService);
    }

    @Test
    void platformRevokeOthersRetainsCurrentSession() {
        var current = session("current", 1L, null);
        var other = session("other", 1L, null);
        when(userSessionRepository.findByUserIdAndTenantIdAndStatusOrderByActivityDesc(1L, null, UserSessionState.ACTIVE))
            .thenReturn(List.of(current, other));
        assertThat(userSessionService.revokeOtherSessions(1L, null, "current", "actor", null)).isEqualTo(1);
        assertThat(current.getStatus()).isEqualTo(UserSessionState.ACTIVE);
        assertThat(other.getStatus()).isEqualTo(UserSessionState.REVOKED);
    }

    private UserSession session(String id, Long user, Long tenant) {
        var value = new UserSession(); value.setSessionId(id); value.setUserId(user);
        value.setTenantId(tenant); value.setStatus(UserSessionState.ACTIVE);
        return value;
    }

}
