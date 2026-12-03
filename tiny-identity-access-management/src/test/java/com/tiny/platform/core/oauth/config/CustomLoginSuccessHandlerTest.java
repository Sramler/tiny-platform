package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationSessionManager;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.core.oauth.service.AuthenticationAuditService;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CustomLoginSuccessHandlerTest {

    @Test
    void productionLoginPostMustRedirectWithoutForwardingOrPromotingMfa() throws Exception {
        for (String destination : List.of("bind", "verify", "home")) {
            var handler = new CustomLoginSuccessHandler(securityService, userRepository,
                    new FrontendProperties(), sessionManager, authUserResolutionService, auditService, admission, clock);
            User user = user();
            when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
            when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                    "totpBound", true, "totpActivated", !destination.equals("bind"),
                    "disableMfa", destination.equals("home"), "skipMfaRemind", false,
                    "forceMfa", destination.equals("bind"), "requireTotp", destination.equals("verify")));
            var authentication = new MultiFactorAuthenticationToken("admin", null,
                    MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                    MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD, List.of());
            var request = loginRequest();
            request.setParameter("redirect", "/platform/tenants");
            var response = new MockHttpServletResponse();
            TenantContext.setActiveTenantId(1L);
            handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));
            assertThat(response.getStatus()).isEqualTo(302);
            assertThat(response.getForwardedUrl()).isNull();
            assertThat(response.getRedirectedUrl()).isEqualTo(destination.equals("home")
                    ? "/platform/tenants"
                    : "/self/security/totp-" + destination + "?redirect=%2Fplatform%2Ftenants");
        }
        verifyNoInteractions(contexts,promotedUsers,totp);
    }

    private final SecurityService securityService = mock(SecurityService.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final AuthUserResolutionService authUserResolutionService = mock(AuthUserResolutionService.class);
    private final org.springframework.security.core.userdetails.UserDetailsService promotedUsers=mock(org.springframework.security.core.userdetails.UserDetailsService.class);
    private final org.springframework.security.web.context.SecurityContextRepository contexts=mock(org.springframework.security.web.context.SecurityContextRepository.class);
    private final com.tiny.platform.identityaccess.application.port.CredentialTotpVerifier totp=mock(com.tiny.platform.identityaccess.application.port.CredentialTotpVerifier.class);
    private final AuthenticationAuditService auditService = mock(AuthenticationAuditService.class);

    private final java.time.Clock clock=java.time.Clock.fixed(java.time.Instant.parse("2026-10-08T00:00:00Z"),java.time.ZoneOffset.UTC);
    private final com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance admission=mock(com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance.class);
    private final MultiFactorAuthenticationSessionManager sessionManager=new MultiFactorAuthenticationSessionManager(promotedUsers,contexts,admission,totp);
    @org.junit.jupiter.api.BeforeEach void originalAdmission(){
        when(admission.validateOriginal(any(),any())).thenAnswer(invocation->((com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot)invocation.getArgument(1)).authorityUntil());
        when(admission.acceptFresh(any(),any(),any())).thenAnswer(call->{
            var target=(com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target)call.getArgument(1);
            return new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(1L,target.tenantId(),target.scopeType(),target.scopeId(),"a".repeat(64),java.time.Instant.EPOCH,call.getArgument(2),call.getArgument(2),call.getArgument(0),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST);
        });
        when(promotedUsers.loadUserByUsername("admin")).thenAnswer(call->new SecurityUser(1L,TenantContext.getActiveTenantId(),"admin","credential-must-not-persist",List.of(),true,true,true,true));
    }
    /** Explicit initial provider fixture; never a request/runtime proof reconstruction. */
    private MultiFactorAuthenticationToken originalIssuerFixture(MultiFactorAuthenticationToken input){
        Long tenant=com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(input);
        if(tenant==null)tenant=TenantContext.getActiveTenantId();
        String scope="PLATFORM".equals(TenantContext.getActiveScopeType())?"PLATFORM":"TENANT";
        if("PLATFORM".equals(scope))tenant=null;
        final Long actualTenant=tenant;
        var origin=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,scope,tenant,tenant,"1",java.time.Instant.EPOCH);
        var factors=input.getCompletedFactors().stream().filter(f->f!=MultiFactorAuthenticationToken.AuthenticationFactorType.UNKNOWN).map(f->new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(1L,f==MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP?12L:11L,1L,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_"+f.name(),clock.instant().minusSeconds(5),origin)).toList();
        var token=new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,input.getCompletedFactors(),com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(input.getAuthorities(),factors));
        token.setDetails(input.getDetails());token.setOriginalAuthentication(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(1L,actualTenant,scope,actualTenant,"a".repeat(64),java.time.Instant.EPOCH,clock.instant().plusSeconds(300),clock.instant().plusSeconds(300),factors,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST));org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(token);return token;
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void modeNoneShouldNotPromoteTotpFactor() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", true,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", false
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        verifyNoInteractions(contexts,promotedUsers,totp);
        verify(userRepository).save(user);
        verify(auditService).recordLoginSuccess(eq("admin"), eq(1L), eq("LOCAL"), eq("PASSWORD"), eq(request));
        assertThat(user.getLastLoginAt()).isNotNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/");
    }

    @Test
    void modeOptionalShouldRedirectToTotpVerifyWhenPasswordOnly() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", false,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", true
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        verifyNoInteractions(contexts,promotedUsers,totp);
        verify(userRepository, never()).save(any(User.class));
        verify(auditService, never()).recordLoginSuccess(any(), any(), any(), any(), any());
        assertThat(response.getRedirectedUrl()).startsWith("http://localhost:5173/self/security/totp-verify");
    }

    @Test
    void modeOptionalShouldKeepTotpInCompletedFactorsOnlyAfterRealTotp() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", false,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", true
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(
                        MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                        MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP
                ),
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        var saved=org.mockito.ArgumentCaptor.forClass(org.springframework.security.core.context.SecurityContext.class);
        verify(contexts).saveContext(saved.capture(),eq(request),eq(response));
        var promoted=(MultiFactorAuthenticationToken)saved.getValue().getAuthentication();
        assertThat(promoted.getCompletedFactors()).containsExactlyInAnyOrder(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP);
        assertThat(((SecurityUser)promoted.getDetails()).getPassword()).isNull();
        assertThat(promoted.getOriginalAuthentication().originalFactors()).allSatisfy(proof->assertThat(proof.verifiedAt()).isEqualTo(clock.instant().minusSeconds(5)));
        verify(userRepository).save(user);
        verify(auditService).recordLoginSuccess(eq("admin"), eq(1L), eq("LOCAL"), eq("MFA"), eq(request));
        assertThat(user.getLastLoginAt()).isNotNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/");
    }

    @Test
    void shouldResolveActiveTenantIdFromSecurityUserDetailsWithoutTenantContext() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 9L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", true,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", false
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                List.of()
        );
        authentication.setDetails(new SecurityUser(user, "", 9L, Set.of()));

        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.clear();
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        verify(authUserResolutionService).resolveUserRecordInActiveTenant("admin", 9L);
        verify(auditService).recordLoginSuccess(eq("admin"), eq(1L), eq("LOCAL"), eq("PASSWORD"), eq(request));
        assertThat(request.getSession(false)).isNotNull();
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(9L);
        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/");
    }

    @Test
    void shouldPreserveIssuerAuthorizeRedirectWhenTotpRequired() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", false,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", true
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        request.setParameter("redirect", "/default/oauth2/authorize?client_id=vue-client");
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        assertThat(response.getRedirectedUrl()).startsWith("http://localhost:5173/self/security/totp-verify");
        assertThat(response.getRedirectedUrl())
                .contains("redirect=%2Fdefault%2Foauth2%2Fauthorize%3Fclient_id%3Dvue-client");
    }

    @Test
    void shouldFallbackToRootWhenRedirectParameterTargetsExternalSite() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", true,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", false
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        request.setScheme("http");
        request.setServerName("localhost");
        request.setServerPort(80);
        request.setParameter("redirect", "https://evil.com/callback");
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/");
    }

    @Test
    void staleSavedApiRequestDoesNotOverrideExplicitSpaDestination() {
        var handler = new CustomLoginSuccessHandler(securityService, userRepository, frontendProperties(),
                sessionManager, authUserResolutionService, auditService, admission, clock);
        var api = new MockHttpServletRequest("GET", "/sys/users/current");
        var response = new MockHttpServletResponse();
        var legacyCache = new HttpSessionRequestCache();
        legacyCache.saveRequest(api, response);
        var login = loginRequest();
        login.setSession((MockHttpSession) api.getSession(false));
        login.setParameter("redirect", "/platform/tenants");
        String intended = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                handler, "extractIntendedUrl", login, response);
        assertThat(intended).isEqualTo("/platform/tenants");
        assertThat(legacyCache.getRequest(login, response)).isNull();
    }

    @Test
    void shouldPreserveSavedRequestAuthorizePathAndNotDirectlyRedirectToClientCallback() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", false,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", true
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
                List.of()
        );

        MockHttpServletRequest authorizeRequest = new MockHttpServletRequest("GET", "/oauth2/authorize");
        authorizeRequest.setSession(loginSession());
        authorizeRequest.setScheme("http");
        authorizeRequest.setServerName("localhost");
        authorizeRequest.setServerPort(80);
        authorizeRequest.setQueryString("client_id=vue-client&redirect_uri=https://client.example.com/callback");
        authorizeRequest.setParameter("client_id", "vue-client");
        authorizeRequest.setParameter("redirect_uri", "https://client.example.com/callback");
        MockHttpServletResponse authorizeResponse = new MockHttpServletResponse();
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.saveRequest(authorizeRequest, authorizeResponse);

        MockHttpSession session = (MockHttpSession) authorizeRequest.getSession(false);
        MockHttpServletRequest loginRequest = loginRequest();
        loginRequest.setScheme("http");
        loginRequest.setServerName("localhost");
        loginRequest.setServerPort(80);
        loginRequest.setSession(session);
        MockHttpServletResponse loginResponse = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(loginRequest, loginResponse, originalIssuerFixture(authentication));

        assertThat(loginResponse.getRedirectedUrl()).startsWith("http://localhost:5173/self/security/totp-verify");
        assertThat(loginResponse.getRedirectedUrl())
                .contains("redirect=%2Foauth2%2Fauthorize%3Fclient_id%3Dvue-client%26redirect_uri%3Dhttps%3A%2F%2Fclient.example.com%2Fcallback");
        assertThat(loginResponse.getRedirectedUrl()).doesNotContain("redirect=https://client.example.com/callback");
    }

    @Test
    void should_resolve_membership_user_and_freeze_active_tenant() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 1L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", true,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", false
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                List.of()
        );
        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.setActiveTenantId(1L);
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        assertThat(request.getSession(false)).isNotNull();
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(1L);
        verify(authUserResolutionService).resolveUserRecordInActiveTenant("admin", 1L);
    }

    @Test
    void should_resolve_user_from_authentication_active_tenant_when_context_missing() throws Exception {
        FrontendProperties frontendProperties = frontendProperties();
        CustomLoginSuccessHandler handler = new CustomLoginSuccessHandler(
                securityService,
                userRepository,
                frontendProperties,
                sessionManager,
                authUserResolutionService,
                auditService, admission, clock
        );

        User user = user();
        when(authUserResolutionService.resolveUserRecordInActiveTenant("admin", 7L)).thenReturn(Optional.of(user));
        when(securityService.getSecurityStatus(user)).thenReturn(Map.of(
                "totpBound", true,
                "totpActivated", true,
                "disableMfa", true,
                "skipMfaRemind", false,
                "forceMfa", false,
                "requireTotp", false
        ));

        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                List.of()
        );
        authentication.setDetails(new SecurityUser(1L, 7L, "admin", "", List.of(), true, true, true, true));
        MockHttpServletRequest request = loginRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        TenantContext.clear();
        handler.onAuthenticationSuccess(request, response, originalIssuerFixture(authentication));

        assertThat(request.getSession(false)).isNotNull();
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(7L);
        verify(authUserResolutionService).resolveUserRecordInActiveTenant("admin", 7L);
    }

    private FrontendProperties frontendProperties() {
        FrontendProperties frontendProperties = new FrontendProperties();
        frontendProperties.setLoginUrl("redirect:http://localhost:5173/login");
        frontendProperties.setTotpBindUrl("redirect:http://localhost:5173/self/security/totp-bind");
        frontendProperties.setTotpVerifyUrl("redirect:http://localhost:5173/self/security/totp-verify");
        return frontendProperties;
    }

    private User user() {
        User user = new User();
        user.setId(1L);
        user.setUsername("admin");
        return user;
    }
    private MockHttpSession loginSession(){var session=new MockHttpSession(){@Override public long getLastAccessedTime(){return clock.instant().toEpochMilli();}};session.setMaxInactiveInterval(1800);return session;}
    private MockHttpServletRequest loginRequest(){var request=new MockHttpServletRequest("POST","/auth/login");request.setSession(loginSession());return request;}

    @Test void missingOriginalOrNonNativeAuthenticationCannotSaveLoginSession() throws Exception {
        var handler=isolatedHandler();TenantContext.setActiveTenantId(1L);
        for(var authentication:List.<org.springframework.security.core.Authentication>of(
                new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,List.of()),
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("admin",null,List.of()))){
            var request=loginRequest();
            org.junit.jupiter.api.Assertions.assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->handler.onAuthenticationSuccess(request,new MockHttpServletResponse(),authentication));
            assertThat(com.tiny.platform.core.oauth.security.SessionTokenSecurityState.readOriginal(request.getSession(false),1,"TENANT",1L,1L)).isNull();
        }
        verifyNoInteractions(contexts,promotedUsers,totp,auditService,securityService);
    }
    @Test void originalProviderScopeMismatchCannotBecomeNewScopeLogin() throws Exception {
        var handler=isolatedHandler();TenantContext.setActiveTenantId(1L);
        var original=originalIssuerFixture(new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,List.of()));
        TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);
        when(authUserResolutionService.resolveUserRecordInPlatform("admin")).thenReturn(Optional.of(user()));
        var request=loginRequest();org.junit.jupiter.api.Assertions.assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->handler.onAuthenticationSuccess(request,new MockHttpServletResponse(),original));
        verifyNoInteractions(contexts,promotedUsers,totp,auditService,securityService);
    }
    @Test void originalAdmissionRevocationStopsBeforeSessionStampOrMfaPromotion() throws Exception {
        var handler=isolatedHandler();TenantContext.setActiveTenantId(1L);
        var original=originalIssuerFixture(new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,List.of()));
        doThrow(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected("Original material revoked")).when(admission).validateOriginal(any(),any());
        var request=loginRequest();org.junit.jupiter.api.Assertions.assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->handler.onAuthenticationSuccess(request,new MockHttpServletResponse(),original));
        assertThat(com.tiny.platform.core.oauth.security.SessionTokenSecurityState.readOriginal(request.getSession(false),1,"TENANT",1L,1L)).isNull();
        verifyNoInteractions(contexts,promotedUsers,totp,auditService,securityService);
    }
    @Test void originalLoginSessionRetainsCanonicalProofAndFiniteAbsoluteDeadline() throws Exception {
        var handler=isolatedHandler();TenantContext.setActiveTenantId(1L);
        when(securityService.getSecurityStatus(any())).thenReturn(Map.of("disableMfa",true));
        var original=originalIssuerFixture(new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,List.of()));
        var request=loginRequest();handler.onAuthenticationSuccess(request,new MockHttpServletResponse(),original);
        var stored=com.tiny.platform.core.oauth.security.SessionTokenSecurityState.readOriginal(request.getSession(false),1,"TENANT",1L,1L);
        assertThat(stored).isEqualTo(original.getOriginalAuthentication());
        assertThat(stored.authenticationUntil()).isEqualTo(clock.instant().plusSeconds(300));
        assertThat(stored.originalFactors().getFirst().verifiedAt()).isEqualTo(clock.instant().minusSeconds(5));
        assertThat(com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.currentDeadline(request.getSession(false),clock.instant())).isEqualTo(stored.authenticationUntil());
        verifyNoInteractions(contexts,promotedUsers,totp);
    }
    private CustomLoginSuccessHandler isolatedHandler(){when(authUserResolutionService.resolveUserRecordInActiveTenant("admin",1L)).thenReturn(Optional.of(user()));return new CustomLoginSuccessHandler(securityService,userRepository,new FrontendProperties(),sessionManager,authUserResolutionService,auditService,admission,clock);}

}
