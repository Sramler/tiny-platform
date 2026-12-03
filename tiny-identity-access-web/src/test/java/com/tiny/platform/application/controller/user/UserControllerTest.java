package com.tiny.platform.application.controller.user;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import com.tiny.platform.infrastructure.auth.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserControllerTest {

    private static void assertActiveTenantResponse(Map<String, Object> payload, long expectedTenantId) {
        assertThat(payload).containsEntry("activeTenantId", expectedTenantId);
    }

    @AfterEach
    void tearDown() {
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        SecurityContextHolder.clearContext();
        TenantContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void retiredGlobalLifecycleRoutesNeverReachUserService() throws Exception {
        UserService users = mock(UserService.class);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            fixture(users,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/sys/users/9"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isMethodNotAllowed());
        for (String verb : List.of("enable", "disable", "delete")) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/users/batch/" + verb)
                .contentType("application/json").content("[9]"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        }
        org.mockito.Mockito.verifyNoInteractions(users);
    }

    @Test
    void retiredGlobalWritesHaveNoStandaloneHttpMapping() throws Exception {
        var users=mock(UserService.class);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            fixture(users,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/users")
            .contentType("application/json").content("{\"username\":\"alice\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/users/9")
            .contentType("application/json").content("{\"username\":\"alice\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isMethodNotAllowed());
        verifyNoInteractions(users);
    }

    @Test
    void nativeScopedUserDetailUsesPortAndNoStoreWithoutLegacyGlobalRead() {
        var users=mock(UserService.class);var queries=mock(com.tiny.platform.identityaccess.application.port.ScopedUserQueries.class);
        var controller=fixture(users,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));
        queries=dependencies.get(controller).queries();
        var summary=new com.tiny.platform.identityaccess.application.model.ScopedUserSummary("9","member9","alice","Tenant display","31","ACTIVE",true);
        when(queries.get(9L)).thenReturn(Optional.of(summary));when(queries.get(99L)).thenReturn(Optional.empty());
        var response=controller.getUser(9L);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody()).isEqualTo(summary);
        assertThat(controller.getUser(99L).getStatusCode().value()).isEqualTo(404);
        verifyNoInteractions(users);
        when(queries.get(9L)).thenThrow(new org.springframework.security.access.AccessDeniedException("Current source revoked"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.getUser(9L));
    }

    @Test
    void should_cover_getCurrentUser_branches() {
        UserService userService = mock(UserService.class);
        NativeAvatarCommands avatars = mock(NativeAvatarCommands.class);
        UserController controller = fixture(userService,mock(AuthenticationAuditQueries.class),avatars);

        var scoped=dependencies.get(controller).queries();
        SecurityContextHolder.clearContext();
        ResponseEntity<Map<String, Object>> unauthenticated = controller.getCurrentUser();
        assertThat(unauthenticated.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauthenticated.getBody()).containsEntry("success", false).containsEntry("error", "用户未认证");

        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getName()).thenReturn("alice");
        SecurityContextHolder.getContext().setAuthentication(auth);
        TenantContext.setActiveTenantId(9L);

        when(userService.findByUsername("alice")).thenReturn(Optional.of(user(1L, "alice")));
        Map<String, Object> successBody = controller.getCurrentUser().getBody();
        assertActiveTenantResponse(successBody, 9L);
        assertThat(successBody)
            .containsEntry("id", "1")
            .containsEntry("username", "alice")
            .containsEntry("enabled", true)
            .containsEntry("accountNonExpired", true)
            .containsEntry("accountNonLocked", true)
            .containsEntry("credentialsNonExpired", true)
            .containsEntry("hasAvatar", false);
        assertThat(successBody).doesNotContainKeys("nickname","email","phone","displayName","profile","failedLoginCount","lastFailedLoginAt");
        assertThat(successBody.get("lastLoginAt")).isEqualTo("2026-03-01T10:00");
        when(avatars.hasOwnAvatar()).thenReturn(true)
            .thenThrow(new org.springframework.security.access.AccessDeniedException("Avatar is restricted"));
        assertThat(controller.getCurrentUser().getBody()).containsEntry("hasAvatar", true);
        assertThat(controller.getCurrentUser().getBody()).containsEntry("hasAvatar", false);
        verify(avatars, org.mockito.Mockito.never()).readOwn();
        verify(avatars, org.mockito.Mockito.never()).closeOutput(any());

        when(userService.findByUsername("alice")).thenReturn(Optional.empty());
        ResponseEntity<Map<String, Object>> notFound = controller.getCurrentUser();
        assertThat(notFound.getStatusCode().value()).isEqualTo(404);
        assertThat(notFound.getBody()).containsEntry("success", false).containsEntry("error", "用户不存在");

        when(userService.findByUsername("alice")).thenThrow(new RuntimeException("boom"));
        ResponseEntity<Map<String, Object>> error = controller.getCurrentUser();
        assertThat(error.getStatusCode().value()).isEqualTo(500);
        assertThat(error.getBody()).containsEntry("success", false).containsEntry("error", "获取用户信息失败");
        verifyNoInteractions(scoped);
    }

    @Test
    void should_prefer_active_tenant_from_authentication_when_context_is_absent() {
        UserService userService = mock(UserService.class);
        UserController controller = fixture(userService,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));

        User user = user(1L, "alice");
        when(userService.findByUsername("alice")).thenReturn(Optional.of(user));

        SecurityUser securityUser = new SecurityUser(
            1L,
            12L,
            "alice",
            "",
            List.of(),
            true,
            true,
            true,
            true
        );
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(securityUser, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(authentication);

        Map<String, Object> body = controller.getCurrentUser().getBody();
        assertActiveTenantResponse(body, 12L);
    }

    @Test
    void should_omit_active_tenant_in_current_user_response_when_platform_scope_is_explicit() {
        UserService userService = mock(UserService.class);
        UserController controller = fixture(userService,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));

        User user = user(1L, "alice");
        when(userService.findByUsername("alice")).thenReturn(Optional.of(user));

        Authentication authentication = mock(Authentication.class);
        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn("alice");
        SecurityContextHolder.getContext().setAuthentication(authentication);
        TenantContext.setActiveTenantId(88L);
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        TenantContext.setActiveScopeId(null);

        Map<String, Object> body = controller.getCurrentUser().getBody();
        assertThat(body).doesNotContainKey("activeTenantId");
        assertThat(body).containsEntry("activeScopeType", TenantContextContract.SCOPE_TYPE_PLATFORM);
        assertThat(body).doesNotContainKey("activeScopeId");
    }

    @Test
    void loginHistoryDelegatesToCurrentPolicyAndPropagatesDenial() {
        var queries=mock(AuthenticationAuditQueries.class);var users=mock(UserService.class);
        var controller=fixture(users,queries,mock(NativeAvatarCommands.class));
        when(queries.currentLoginHistory(0,20)).thenReturn(new AuthenticationAuditQueries.LoginResult(List.of(),0,0,20));
        assertThat(controller.getCurrentUserLoginHistory(PageRequest.of(0,20),Map.of()).getBody()).containsEntry("totalElements",0L);
        org.mockito.Mockito.verifyNoInteractions(users);
        when(queries.currentLoginHistory(0,20)).thenThrow(new org.springframework.security.access.AccessDeniedException("revoked"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
            ()->controller.getCurrentUserLoginHistory(PageRequest.of(0,20),Map.of()));
        org.junit.jupiter.api.Assertions.assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,
            ()->controller.getCurrentUserLoginHistory(PageRequest.of(0,20),Map.of("userId","2")));
    }

    @Test
    void getCurrentUser_should_include_active_scope_and_permissionsVersion_when_session_has_scope() {
        UserService userService = mock(UserService.class);
        UserController controller = fixture(userService,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));

        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 9L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "TENANT");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 9L);
        httpRequest.setSession(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));

        SecurityUser su = new SecurityUser(1L, 9L, "alice", "", List.of(), true, true, true, true, "pv-scope");
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(su, null, List.of()));

        when(userService.findByUsername("alice")).thenReturn(Optional.of(user(1L, "alice")));

        try {
            Map<String, Object> body = controller.getCurrentUser().getBody();
            assertThat(body).containsEntry("activeScopeType", "TENANT");
            assertThat(body).containsEntry("activeScopeId", 9L);
            assertThat(body).containsEntry("permissionsVersion", "pv-scope");
        } finally {
            RequestContextHolder.resetRequestAttributes();
            SecurityContextHolder.clearContext();
        }
    }

    private static final java.time.Instant ISSUED=java.time.Instant.parse("2026-10-08T00:00:00Z");
    private static final java.time.Instant UNTIL=ISSUED.plusSeconds(300);

    @Test
    void switchTargetPreservesGlobalOriginalFactorDateAndFiniteDeadline() throws Exception {
        var users=mock(UserService.class);var details=mock(UserDetailsService.class);
        var controller=fixture(users,mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        var acceptance=installScopeAcceptance(controller,2L);
        var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,2L);
        var original=SecurityContextHolder.getContext().getAuthentication();
        when(details.loadUserByUsername("alice")).thenAnswer(call->{
            var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
            assertThat(stamp.scopeId()).isEqualTo(9L);
            assertThat(stamp.authenticationUntil()).isEqualTo(UNTIL);
            assertThat(stamp.originalFactors().getFirst().verifiedAt()).isEqualTo(ISSUED);
            assertThat(TenantContext.getActiveScopeId()).isEqualTo(9L);
            return new SecurityUser(5L,9L,"alice","credential-hash-must-never-persist",List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN")),true,true,true,true,"pv9");
        });
        var response=controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT","9"),request,new MockHttpServletResponse());
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody()).containsEntry("activeScopeId","9").containsEntry("activeTenantId","9");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(9L);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotSameAs(original);
        var stored=(org.springframework.security.core.context.SecurityContext)session.getAttribute(org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(stored).isNotNull();
        var nativeToken=(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken)stored.getAuthentication();
        assertThat(nativeToken.getOriginalAuthentication().scopeType()).isEqualTo("TENANT");
        assertThat(nativeToken.getOriginalAuthentication().scopeId()).isEqualTo(9L);
        assertThat(nativeToken.getOriginalAuthentication().tokenSecurityVersion()).isEqualTo("a".repeat(64));
        assertThat(nativeToken.getOriginalAuthentication().authenticationUntil()).isEqualTo(UNTIL);
        assertThat(nativeToken.getOriginalAuthentication().originalFactors().getFirst().verifiedAt()).isEqualTo(ISSUED);
        assertThat(nativeToken.getOriginalAuthentication().originalFactors().getFirst().verificationOrigin().scopeId()).isEqualTo(2L);
        var nextRequest=new MockHttpServletRequest();nextRequest.setSession(session);
        var loaded=new org.springframework.security.web.context.HttpSessionSecurityContextRepository().loadDeferredContext(nextRequest).get();
        var loadedNative=(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken)loaded.getAuthentication();
        assertThat(loadedNative.getOriginalAuthentication().scopeId()).isEqualTo(9L);
        assertThat(((SecurityUser)loadedNative.getDetails()).getActiveTenantId()).isEqualTo(9L);
        assertThat(((SecurityUser)nativeToken.getDetails()).getPassword()).isNull();
        assertThat(((SecurityUser)loadedNative.getDetails()).getPassword()).isNull();
        assertThat(nativeToken.getCredentials()).isNull();
        var bytes=new java.io.ByteArrayOutputStream();
        try(var output=new java.io.ObjectOutputStream(bytes)){output.writeObject(stored);}
        assertThat(new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("credential-hash-must-never-persist");
        final org.springframework.security.core.context.SecurityContext deserialized;
        try(var input=new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))){deserialized=(org.springframework.security.core.context.SecurityContext)input.readObject();}
        var restored=(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken)deserialized.getAuthentication();
        assertThat(((SecurityUser)restored.getDetails()).getPassword()).isNull();
        assertThat(restored.getOriginalAuthentication()).isEqualTo(nativeToken.getOriginalAuthentication());
        assertThat(restored.getOriginalAuthentication().authenticationUntil()).isEqualTo(UNTIL);
        assertThat(restored.getOriginalAuthentication().authorityUntil()).isEqualTo(UNTIL);

        assertThat(response.getBody()).containsEntry("bearerAuthorizationRequired",false).doesNotContainKey("tokenRefreshRequired");

        var factors=SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
            .filter(a->a instanceof org.springframework.security.core.authority.FactorGrantedAuthority)
            .map(a->(org.springframework.security.core.authority.FactorGrantedAuthority)a).toList();
        assertThat(factors).hasSize(1);assertThat(factors.getFirst().getIssuedAt()).isEqualTo(ISSUED);
        verify(acceptance).accept(eq(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",9L,9L)),any());
    }

    @Test
    void switchReloadUsesCurrentIdleFenceWhileSessionKeepsCanonicalOriginalDeadline() {
        var details=mock(UserDetailsService.class);var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        installScopeAcceptance(controller,2L);var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var currentIdle=ISSUED.plusSeconds(120);
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(
            original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),UNTIL,currentIdle,original.originalFactors(),original.kind()));
        when(details.loadUserByUsername("alice")).thenAnswer(call->{
            var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
            assertThat(stamp.scopeId()).isEqualTo(9L);assertThat(stamp.authenticationUntil()).isEqualTo(UNTIL);assertThat(stamp.authorityUntil()).isEqualTo(currentIdle);
            return new SecurityUser(5L,9L,"alice","material-must-not-persist",List.of(),true,true,true,true);
        });
        var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);
        assertThat(controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT","9"),request,new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(200);
        var context=(org.springframework.security.core.context.SecurityContext)session.getAttribute(org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        var token=(com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken)context.getAuthentication();
        assertThat(token.getOriginalAuthentication().authenticationUntil()).isEqualTo(UNTIL);
        assertThat(token.getOriginalAuthentication().authorityUntil()).isEqualTo(UNTIL);
        assertThat(token.getOriginalAuthentication().originalFactors()).isEqualTo(original.originalFactors());
        assertThat(((SecurityUser)token.getDetails()).getPassword()).isNull();
    }

    @Test
    void platformSwitchClearsTenantAndOnlyReplaysAcceptedVerifiedFactors() {
        var details=mock(UserDetailsService.class);
        var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        installScopeAcceptance(controller,2L);
        // A raw authority is not evidence and must not survive target acceptance.
        var old=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(old.getPrincipal(),null,List.of(new SimpleGrantedAuthority("FACTOR_TOTP"))));
        when(details.loadUserByUsername("alice")).thenReturn(new SecurityUser(5L,null,"alice","",List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")),true,true,true,true));
        var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);request.addHeader("Authorization","Bearer original-A");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,2L);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,2L);
        var response=controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("PLATFORM",null),request,new MockHttpServletResponse());
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("bearerAuthorizationRequired",true).doesNotContainKey("tokenRefreshRequired");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isNull();
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isNull();
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("PLATFORM");
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities()).noneMatch(a->"FACTOR_TOTP".equals(a.getAuthority()));
    }

    @Test
    void targetReauthenticationRequiredLeavesSessionAndAuthenticationUnchanged() {
        var details=mock(UserDetailsService.class);var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        var port=installScopeAcceptance(controller,2L);
        org.mockito.Mockito.doThrow(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.TargetReauthenticationRequired(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",9L,9L))).when(port).accept(any(),any());
        var contexts=dependencies.get(controller).contexts();
        var original=SecurityContextHolder.getContext().getAuthentication();var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,2L);session.setAttribute("sentinel","unchanged");
        var response=controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT","9"),request,new MockHttpServletResponse());
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code","TARGET_REAUTHENTICATION_REQUIRED");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(2L);
        assertThat(session.getAttribute("sentinel")).isEqualTo("unchanged");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(original);
        verifyNoInteractions(details,contexts);
    }

    @Test
    void unavailableTargetKeepsOriginalSessionAndOriginalAuthentication() {
        var details = mock(UserDetailsService.class);
        var controller = fixture(mock(UserService.class), mock(AuthenticationAuditQueries.class), mock(NativeAvatarCommands.class), details);
        var acceptance = installScopeAcceptance(controller, 2L);
        org.mockito.Mockito.doThrow(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.TargetUnavailable())
            .when(acceptance).accept(any(), any());
        var request = new MockHttpServletRequest();
        var session = new MockHttpSession();
        request.setSession(session);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 2L);
        var original = SecurityContextHolder.getContext().getAuthentication();

        var response = controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT", "9"), request, new MockHttpServletResponse());

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).containsOnlyKeys("code").containsEntry("code", "TARGET_SCOPE_UNAVAILABLE");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(2L);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(original);
        verifyNoInteractions(details, dependencies.get(controller).contexts());
    }

    @Test
    void targetPasswordVerificationFailureDoesNotChangeSessionOrCallAcceptance() {
        var details=mock(UserDetailsService.class);var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        var port=installScopeAcceptance(controller,2L);var verifier=dependencies.get(controller).verifier();
        when(verifier.verifyPassword(eq(5L),any(),eq("wrong"))).thenThrow(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.TargetVerificationFailed());
        var contexts=dependencies.get(controller).contexts();
        var original=SecurityContextHolder.getContext().getAuthentication();var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,2L);
        var response = controller.reauthenticateActiveScope(new UserController.ActiveScopeReauthenticationRequest("TENANT","9","wrong"),request,new MockHttpServletResponse());
        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody()).containsOnlyKeys("code").containsEntry("code","TARGET_VERIFICATION_FAILED");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(2L);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(original);verifyNoInteractions(port,details,contexts);
    }

    @Test
    void reauthenticationUsesVerifiedTargetMaterialAndDoesNotRestampOldFactor() {
        var details=mock(UserDetailsService.class);var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        var acceptance=installScopeAcceptance(controller,2L);var verifier=dependencies.get(controller).verifier();
        var target=new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",9L,9L);
        var verified=ISSUED.plusSeconds(60);
        var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(5L,91L,2L,
            new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.TENANT,9L),
            "FACTOR_PASSWORD",verified,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,"TENANT",9L,9L,"2",java.time.Instant.EPOCH));
        when(verifier.verifyPassword(5L,target,"target-secret")).thenReturn(proof);
        when(details.loadUserByUsername("alice")).thenReturn(new SecurityUser(5L,9L,"alice","",List.of(),true,true,true,true));
        var response=controller.reauthenticateActiveScope(new UserController.ActiveScopeReauthenticationRequest("TENANT","9","target-secret"),new MockHttpServletRequest(),new MockHttpServletResponse());
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(acceptance).accept(eq(target),eq(List.of(proof)));
        var factor=SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().filter(a->a instanceof org.springframework.security.core.authority.FactorGrantedAuthority).map(a->(org.springframework.security.core.authority.FactorGrantedAuthority)a).findFirst().orElseThrow();
        assertThat(factor.getIssuedAt()).isEqualTo(verified).isNotEqualTo(ISSUED);
    }

    @Test
    void targetAuthorityReloadFailureNeverSavesOrChangesSessionScope() {
        var details=mock(UserDetailsService.class);var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),details);
        installScopeAcceptance(controller,2L);var contexts=dependencies.get(controller).contexts();
        when(details.loadUserByUsername("alice")).thenThrow(new org.springframework.security.access.AccessDeniedException("Target role reload denied"));
        var request=new MockHttpServletRequest();var session=new MockHttpSession();request.setSession(session);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,2L);
        var original=SecurityContextHolder.getContext().getAuthentication();
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT","9"),request,new MockHttpServletResponse()));
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(2L);assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(original);verifyNoInteractions(contexts);
    }

    @Test
    void numericTargetJsonIsRejectedBeforeAcceptance() throws Exception {
        var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));
        var port=installScopeAcceptance(controller,2L);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/users/current/active-scope")
            .contentType("application/json").content("{\"scopeType\":\"TENANT\",\"scopeId\":9}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        verifyNoInteractions(port);
    }

    @Test
    void invalidScopeOrMissingOriginalRequestCannotReachAcceptance() {
        var controller=fixture(mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class));
        var port=installScopeAcceptance(controller,2L);var request=new MockHttpServletRequest();
        for(String retired:List.of("ORG","DEPT","INVALID"))org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest(retired,"9"),request,new MockHttpServletResponse()));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        org.junit.jupiter.api.Assertions.assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->controller.switchActiveScope(new UserController.ActiveScopeSwitchRequest("TENANT","9"),request,new MockHttpServletResponse()));
        verifyNoInteractions(port);
    }

    private static com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance installScopeAcceptance(UserController controller,Long tenant) {
        var origin=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,"TENANT",2L,2L,"1",java.time.Instant.EPOCH);
        var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(5L,31L,1L,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",ISSUED,origin);
        var snapshot=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(5L,tenant,tenant==null?"PLATFORM":"TENANT",tenant,"b".repeat(64),java.time.Instant.EPOCH,UNTIL,UNTIL,List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST);
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(snapshot);
        var principal=new SecurityUser(5L,tenant,"alice","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_PASSWORD").issuedAt(ISSUED).build())));
        var port=dependencies.get(controller).acceptance();
        when(port.accept(any(),any())).thenAnswer(call->{
            var target=(com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target)call.getArgument(0);
            List<com.tiny.platform.identityaccess.application.model.CredentialRealmProof> factors=call.getArgument(1);
            return new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.AcceptedScope(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(5L,target.tenantId(),target.scopeType(),target.scopeId(),"a".repeat(64),java.time.Instant.EPOCH,UNTIL,UNTIL,factors,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST),factors);
        });
        return port;
    }

    private record Dependencies(com.tiny.platform.identityaccess.application.port.ScopedUserQueries queries,
        com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance acceptance,
        com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier verifier,
        org.springframework.security.web.context.SecurityContextRepository contexts,
        com.tiny.platform.core.oauth.security.AuthUserResolutionService resolver) {}
    private static final Map<UserController,Dependencies> dependencies=new java.util.WeakHashMap<>();
    private static UserController fixture(UserService users,AuthenticationAuditQueries audit,NativeAvatarCommands avatar) {
        return fixture(users,audit,avatar,mock(UserDetailsService.class));
    }
    private static UserController fixture(UserService users,AuthenticationAuditQueries audit,NativeAvatarCommands avatar,UserDetailsService details) {
        when(avatar.readOwn()).thenThrow(new org.springframework.security.access.AccessDeniedException("No native avatar source in user fixture"));
        var queries=mock(com.tiny.platform.identityaccess.application.port.ScopedUserQueries.class);
        var acceptance=mock(com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.class);
        var verifier=mock(com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier.class);
        var contexts=org.mockito.Mockito.spy(new org.springframework.security.web.context.HttpSessionSecurityContextRepository());
        var resolver = mock(com.tiny.platform.core.oauth.security.AuthUserResolutionService.class);
        var controller=new UserController(users,audit,avatar,details,
            resolver,
            mock(com.tiny.platform.core.oauth.security.PermissionVersionService.class),acceptance,queries,verifier,contexts);
        dependencies.put(controller,new Dependencies(queries,acceptance,verifier,contexts,resolver));return controller;
    }
    @Test
    void currentUserSeparatesScopedBusinessActionsRolesAndProvenAuthenticationMethods() {
        var users = mock(UserService.class);
        var controller = fixture(users, mock(AuthenticationAuditQueries.class), mock(NativeAvatarCommands.class));
        when(dependencies.get(controller).resolver().resolveUserRecordByIdInScope(1L, 12L, "TENANT"))
            .thenReturn(Optional.of(user(1L, "renamed-alice")));
        var read = new SimpleGrantedAuthority("system:user:profile:read");
        var principal = new SecurityUser(1L, 12L, "alice", null, List.of(read, new SimpleGrantedAuthority("system:user:edit")),
            Set.of("ROLE_MEMBER"), true, true, true, true);
        var mapped = List.of(read, new SimpleGrantedAuthority("system:user:delete"), new SimpleGrantedAuthority("ROLE_MEMBER"),
            new SimpleGrantedAuthority("SCOPE_openid"), new SimpleGrantedAuthority("FACTOR_EMAIL"),
            new SimpleGrantedAuthority("VERIFIED_CREDENTIAL:FACTOR_EMAIL"));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, mapped));
        TenantContext.setActiveTenantId(12L);
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveScopeId(12L);
        var origin = new CredentialRealmProof.VerificationOrigin("1", java.time.Instant.EPOCH, "TENANT", 12L, 12L,
            "1", java.time.Instant.EPOCH);
        var realm = new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT, 12L);
        var proofs = List.of(new CredentialRealmProof(1L, 13L, 1L, realm, "FACTOR_TOTP", ISSUED, origin),
            new CredentialRealmProof(1L, 14L, 1L, realm, "FACTOR_PASSWORD", ISSUED, origin));
        var credential = new VerifiedCredentialContext.Snapshot(1L, 12L, "TENANT", 12L, "b".repeat(64),
            java.time.Instant.EPOCH, UNTIL, UNTIL, proofs, VerifiedCredentialContext.Kind.REQUEST);
        try (var admitted = VerifiedCredentialContext.bind(credential)) {
            assertThat(controller.getCurrentUser().getBody())
                .containsEntry("username", "renamed-alice")
                .containsEntry("authorities", List.of("system:user:profile:read"))
                .containsEntry("authenticationMethods", List.of("password", "totp"))
                .containsEntry("roles", List.of("ROLE_MEMBER"))
                .doesNotContainKeys("permissions", "roleCodes", "verifiedFactors");
            TenantContext.setActiveScopeId(13L);
            org.junit.jupiter.api.Assertions.assertThrows(VerifiedCredentialContext.Rejected.class, controller::getCurrentUser);
        }
    }

    @Test void allTenDependenciesAreMandatoryAndNoCompatibilityConstructorRemains() throws Exception {
        var constructor=UserController.class.getConstructors();assertThat(constructor).hasSize(1);
        assertThat(constructor[0].getParameterCount()).isEqualTo(10);
        Object[] complete={mock(UserService.class),mock(AuthenticationAuditQueries.class),mock(NativeAvatarCommands.class),mock(UserDetailsService.class),
            mock(com.tiny.platform.core.oauth.security.AuthUserResolutionService.class),mock(com.tiny.platform.core.oauth.security.PermissionVersionService.class),
            mock(com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.class),mock(com.tiny.platform.identityaccess.application.port.ScopedUserQueries.class),
            mock(com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier.class),new org.springframework.security.web.context.HttpSessionSecurityContextRepository()};
        for(int index=0;index<complete.length;index++){Object[] invalid=complete.clone();invalid[index]=null;
            var failure=org.junit.jupiter.api.Assertions.assertThrows(java.lang.reflect.InvocationTargetException.class,()->constructor[0].newInstance(invalid));
            assertThat(failure.getCause()).isInstanceOf(NullPointerException.class);
        }
        for(var field:UserController.class.getDeclaredFields())assertThat(field.getAnnotations()).noneMatch(a->a.annotationType().getSimpleName().equals("Autowired"));
    }

    private static User user(Long id, String username) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname("Alice");
        user.setEnabled(true);
        user.setAccountNonExpired(true);
        user.setAccountNonLocked(true);
        user.setCredentialsNonExpired(true);
        user.setEmail("alice@example.com");
        user.setPhone("13800000000");
        user.setLastLoginAt(LocalDateTime.of(2026, 3, 1, 10, 0));
        user.setLastLoginIp("127.0.0.1");
        user.setLastLoginDevice("Chrome");
        user.setFailedLoginCount(2);
        user.setLastFailedLoginAt(LocalDateTime.of(2026, 3, 1, 9, 0));
        return user;
    }
}
