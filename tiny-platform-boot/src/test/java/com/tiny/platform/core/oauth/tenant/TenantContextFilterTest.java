package com.tiny.platform.core.oauth.tenant;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.infrastructure.auth.org.domain.OrganizationUnit;
import com.tiny.platform.infrastructure.auth.org.repository.OrganizationUnitRepository;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantContextFilterTest {

    private static com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance originalAdmission(){var admission=Mockito.mock(com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance.class);Mockito.lenient().when(admission.validateOriginal(Mockito.anyList(),Mockito.any())).thenAnswer(call->((com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot)call.getArgument(1)).authorityUntil());return admission;}

    private final TenantRepository tenantRepository = Mockito.mock(TenantRepository.class);
    private final TenantContextFilter filter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void shouldRejectWhenAuthenticatedTenantMismatchesHeaderTenant() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.addHeader(TenantContextContract.ACTIVE_TENANT_ID_HEADER, "2");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_mismatch");
    }

    @Test
    void shouldFreezeTenantIdInSessionAfterAuthenticatedRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        SecurityUser principal = new SecurityUser(
                1L,
                9L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        installOriginalSessionFixture(request,9L,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(9L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_SESSION);
        assertThat(request.getSession(false)).isNotNull();
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(9L);
        assertThat(TenantContext.getActiveTenantId()).isNull();
    }

    @Test
    void shouldResolveTenantFromPartialMfaTokenWithFactors() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/self/security/status");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        SecurityUser details = new SecurityUser(
                1L,
                6L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true
        );
        MultiFactorAuthenticationToken auth = new MultiFactorAuthenticationToken(
                "admin",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
                List.of()
        );
        auth.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(auth);

        installOriginalSessionFixture(request,6L,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(6L);
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(6L);
    }

    @Test
    void shouldMarkTenantSourceAsTokenForJwtAuthentication() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("activeTenantId", 7L)
                .subject("admin")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_USER"))
        );

        installOriginalBearerFixture(request,7L,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(7L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_TOKEN);
    }

    @Test
    void shouldUseActiveTenantIdClaimForJwtAuthentication() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("activeTenantId", 8L)
                .subject("admin")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_USER"))
        );

        installOriginalBearerFixture(request,8L,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(8L);
    }

    @Test
    void shouldRejectUnauthenticatedNonLoginRequestEvenWithTenantHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.addHeader(TenantContextContract.ACTIVE_TENANT_ID_HEADER, "1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("missing_tenant");
    }

    @Test
    void shouldDelegateOnlyUnscopedAnonymousBusinessRequestsToAuthentication() throws Exception {
        for (String method : List.of("GET", "POST", "DELETE")) {
            var request = new MockHttpServletRequest(method, "/sys/users");
            request.setRequestedSessionId("expired-original-session");
            var response = new MockHttpServletResponse();
            var called = new AtomicBoolean();
            filter.doFilter(request, response, (req, resp) -> {
                called.set(true);
                assertThat(TenantContext.getActiveTenantId()).isNull();
                assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull();
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
                ((jakarta.servlet.http.HttpServletResponse)resp).setStatus(401);
            });
            assertThat(called).isTrue();
            assertThat(response.getStatus()).isEqualTo(401);
        }
        Mockito.verifyNoInteractions(tenantRepository);
    }

    @Test
    void authenticatedPrincipalWithoutScopeStillCannotBypassScopeValidation() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("authenticated", "", List.of()));
        var request = new MockHttpServletRequest("GET", "/sys/users");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req,resp) -> {throw new AssertionError("scope required");});
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("missing_tenant");
    }

    @Test
    void malformedBearerAndExplicitSessionScopeCannotUseAnonymousDelegation() throws Exception {
        for (boolean bearer : List.of(true, false)) {
            var request = new MockHttpServletRequest("GET", "/sys/users");
            if (bearer) request.addHeader("Authorization", "Bearer ");
            else request.getSession().setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "UNSUPPORTED");
            var response = new MockHttpServletResponse();
            filter.doFilter(request,response,(req,resp) -> {throw new AssertionError("explicit source must be validated");});
            assertThat(response.getStatus()).isEqualTo(bearer ? 400 : 403);
        }
    }

    @Test
    void shouldPassAnonymousCurrentUserProbeToSpringSecurityWithoutTenantContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/users/current");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainRan = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, resp) -> chainRan.set(true));

        assertThat(chainRan.get()).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        verify(tenantRepository, never()).findLoginBlockedLifecycleStatus(anyLong());
    }

    @Test
    void shouldNotBypassCurrentUserProbeWhenBearerIsPresent() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/users/current");
        request.addHeader("Authorization", "Bearer invalid-token-without-tenant");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("missing_tenant");
    }

    @Test
    void defaultIssuerOauth2TokenPostSkipsTenantContextFilter() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainRan = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, resp) -> chainRan.set(true));
        assertThat(chainRan.get()).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void tenantPrefixedOauth2TokenPostStillRunsTenantContextFilter() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(99L);
        tenant.setCode("acme");
        tenant.setName("acme");
        tenant.setEnabled(true);
        when(tenantRepository.findByCode("acme")).thenReturn(Optional.of(tenant));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/oauth2/token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        filter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(99L);
    }

    @Test
    void platformIssuerOauth2TokenPostRunsAsPlatformScopeWithoutTenantLookup() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/platform/oauth2/token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isNull();
        assertThat(scopeTypeInChain.get()).isEqualTo(TenantContextContract.SCOPE_TYPE_PLATFORM);
        verify(tenantRepository, never()).findByCode("platform");
    }

    @Test
    void shouldAllowPlatformUserinfoWhenBearerIssuerIsPlatformWithoutTenantClaim() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/platform/userinfo");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"platform_admin","iss":"http://localhost:9000/platform"}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();

        installOriginalBearerFixture(request,null,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isNull();
        assertThat(scopeTypeInChain.get()).isEqualTo(TenantContextContract.SCOPE_TYPE_PLATFORM);
    }

    @Test
    void shouldStillRejectBearerRequestWithoutTenantWhenNoPlatformSignalExists() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"tenant_admin"}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).contains("missing_tenant");
    }

    @Test
    void issuerTenantSupportShouldTreatPlatformAsIssuerKeyNotTenantCode() {
        assertThat(IssuerTenantSupport.extractIssuerKeyFromRequestPath("/platform/oauth2/token"))
            .isEqualTo(IssuerTenantSupport.PLATFORM_ISSUER_KEY);
        assertThat(IssuerTenantSupport.extractTenantCodeFromRequestPath("/platform/oauth2/token")).isNull();
        assertThat(IssuerTenantSupport.extractIssuerKeyFromIssuer("http://localhost:9000/platform"))
            .isEqualTo(IssuerTenantSupport.PLATFORM_ISSUER_KEY);
        assertThat(IssuerTenantSupport.extractTenantCodeFromIssuer("http://localhost:9000/platform")).isNull();
    }

    @Test
    void issuerTenantSupportDefaultProtocolPostEndpointsMatchLiteralPathsOnly() {
        assertThat(IssuerTenantSupport.isDefaultIssuerOAuth2ProtocolPostEndpoint("/oauth2/token")).isTrue();
        assertThat(IssuerTenantSupport.isDefaultIssuerOAuth2ProtocolPostEndpoint("/oauth2/revoke")).isTrue();
        assertThat(IssuerTenantSupport.isDefaultIssuerOAuth2ProtocolPostEndpoint("/acme/oauth2/token")).isFalse();
        assertThat(IssuerTenantSupport.isDefaultIssuerOAuth2ProtocolPostEndpoint("/oauth2/token/extra")).isFalse();
    }

    @Test
    void shouldRejectRequestsForDecommissionedActiveTenant() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                15L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(tenantRepository.findLoginBlockedLifecycleStatus(15L)).thenReturn(Optional.of("DECOMMISSIONED"));

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_decommissioned");
    }

    @Test
    void shouldRejectRequestsForFrozenActiveTenant() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                16L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(tenantRepository.findLoginBlockedLifecycleStatus(16L)).thenReturn(Optional.of("FROZEN"));

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_frozen");
    }

    @Test
    void lifecycleBlockedTenantCannotUseTenantDirectoryPathOrAuthorityAsBypass() throws Exception {
        for (String lifecycle : List.of("FROZEN", "DECOMMISSIONED")) {
            for (String path : List.of("/sys/tenants", "/sys/tenants/16", "/sys/tenants/16/permission-summary")) {
                var principal = new SecurityUser(1L,16L,"admin","",List.of(),true,true,true,true);
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    principal,null,AuthorityUtils.createAuthorityList("ROLE_ADMIN","system:tenant:view","platform:tenant:view","platform:tenant:list")));
                when(tenantRepository.findLoginBlockedLifecycleStatus(16L)).thenReturn(Optional.of(lifecycle));
                var response = new MockHttpServletResponse();
                filter.doFilter(new MockHttpServletRequest("GET",path),response,(req,resp)->{
                    throw new AssertionError("blocked tenant must never reach the target PBAC");
                });
                assertThat(response.getStatus()).isEqualTo(403);
                assertThat(response.getContentAsString()).contains(lifecycle.equals("FROZEN")?"tenant_frozen":"tenant_decommissioned");
            }
        }
    }

    @Test
    void shouldRejectWhitelistedAuditReadWhenPlatformScopeIsNotExplicit() throws Exception {
        TenantContextFilter platformFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/audit/authorization");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();

        SecurityUser principal = new SecurityUser(
            1L,
            50L,
            "platform-admin",
            "",
            List.of(),
            true,
            true,
            true,
            true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            AuthorityUtils.createAuthorityList("system:audit:auth:view")
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(tenantRepository.findLoginBlockedLifecycleStatus(50L)).thenReturn(Optional.of("FROZEN"));

        platformFilter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_frozen");
    }

    @Test
    void shouldRejectNonWhitelistedReadForFrozenPlatformScope() throws Exception {
        TenantContextFilter platformFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
            1L,
            50L,
            "platform-admin",
            "",
            List.of(),
            true,
            true,
            true,
            true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            AuthorityUtils.createAuthorityList("system:audit:auth:view")
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(tenantRepository.findLoginBlockedLifecycleStatus(50L)).thenReturn(Optional.of("FROZEN"));

        platformFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_frozen");
    }

    @Test
    void shouldRejectWhitelistedReadWithoutExplicitPlatformScopeForDecommissionedTenant() throws Exception {
        TenantContextFilter platformFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/audit/authentication/export");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();

        SecurityUser principal = new SecurityUser(
            1L,
            60L,
            "platform-admin",
            "",
            List.of(),
            true,
            true,
            true,
            true
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(
            principal,
            null,
            AuthorityUtils.createAuthorityList("system:audit:authentication:view")
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(tenantRepository.findLoginBlockedLifecycleStatus(60L)).thenReturn(Optional.of("DECOMMISSIONED"));

        platformFilter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("tenant_decommissioned");
    }

    @Test
    void shouldUsePlatformScopeForLoginPostWithoutTenantCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> scopeInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> scopeInChain.set(TenantContext.getActiveScopeType()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(scopeInChain.get()).isEqualTo(TenantContextContract.SCOPE_TYPE_PLATFORM);
    }

    @Test
    void shouldIgnoreSessionTenantForPlatformLoginPostWithoutTenantCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.getSession(true).setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 99L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> scopeInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            scopeInChain.set(TenantContext.getActiveScopeType());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isNull();
        assertThat(scopeInChain.get()).isEqualTo(TenantContextContract.SCOPE_TYPE_PLATFORM);
    }

    @Test
    void shouldAcceptTenantCodeFromLoginFormBeforeAuthentication() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(88L);
        tenant.setCode("acme");
        tenant.setName("acme");
        tenant.setEnabled(true);
        when(tenantRepository.findByCode("acme")).thenReturn(Optional.of(tenant));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.setParameter("tenantCode", "acme");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(88L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_LOGIN_PARAM);
    }

    @Test
    void shouldAllowFrozenTenantLoginPostToReachAuthenticationFlow() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(89L);
        tenant.setCode("bench");
        tenant.setName("bench");
        tenant.setEnabled(true);
        when(tenantRepository.findByCode("bench")).thenReturn(Optional.of(tenant));
        when(tenantRepository.findLoginBlockedLifecycleStatus(89L)).thenReturn(Optional.of("FROZEN"));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.setParameter("tenantCode", "bench");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(89L);
    }

    @Test
    void shouldAcceptTenantFromBearerTokenForProtectedRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithActiveTenantId(1L));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        installOriginalBearerFixture(request,1L,null);
        nativeFixtureFilter().doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_TOKEN);
    }

    @Test
    void shouldRejectBearerTokenWhenPermissionsVersionMismatches() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "authorities":["ROLE_ADMIN","system:user:list"],"permissionsVersion":"stale-v1"}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("fresh-v2");

        installOriginalBearerFixture(request,1L,"stale-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
        assertThat(response.getContentAsString()).contains("stale_permissions");
    }

    @Test
    void shouldAcceptBearerTokenWhenPermissionsVersionMatches() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "authorities":["ROLE_ADMIN","system:user:list"],"permissionsVersion":"perm-v1"}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("perm-v1");

        installOriginalBearerFixture(request,1L,"perm-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
    }

    @Test
    void shouldAcceptBearerTokenWhenPermissionsVersionMatchesEvenIfAuthorityClaimsAreEmpty() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "authorities":[],"permissions":[],"permissionsVersion":"perm-v1"}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("perm-v1");

        installOriginalBearerFixture(request,1L,"perm-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
    }

    @Test
    void shouldRejectBearerTokenWhenTokenSecurityVersionMismatches() throws Exception {
        TokenSecurityStateService tokenSecurityStateService = Mockito.mock(TokenSecurityStateService.class);
        TenantContextFilter tokenSecurityFilter = new TenantContextFilter(tenantRepository,
                null,
                tokenSecurityStateService, java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "tokenSecurityVersion":"old-token-security","iat":1778234400}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(tokenSecurityStateService.resolveEffectiveState(eq(1L), eq(1L), eq("TENANT"), eq(1L)))
            .thenReturn(new TokenSecurityState(
                1L,
                1L,
                "TENANT",
                1L,
                "new-token-security",
                LocalDateTime.of(1970, 1, 1, 0, 0),
                1L,
                2L
            ));

        tokenSecurityFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
        assertThat(response.getContentAsString()).contains("token_revoked");
    }

    @Test
    void shouldAcceptBearerTokenWhenTokenSecurityStateMatches() throws Exception {
        TokenSecurityStateService tokenSecurityStateService = Mockito.mock(TokenSecurityStateService.class);
        TenantContextFilter tokenSecurityFilter = new TenantContextFilter(tenantRepository,
                null,
                tokenSecurityStateService, java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "tokenSecurityVersion":"token-security-v1","iat":1778234400}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        when(tokenSecurityStateService.resolveEffectiveState(eq(1L), eq(1L), eq("TENANT"), eq(1L)))
            .thenReturn(new TokenSecurityState(
                1L,
                1L,
                "TENANT",
                1L,
                "token-security-v1",
                LocalDateTime.of(1970, 1, 1, 0, 0),
                1L,
                1L
            ));

        tokenSecurityFilter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
    }

    @Test
    void shouldRejectBearerTokenWhenIssuedBeforeTokenNotBefore() throws Exception {
        TokenSecurityStateService tokenSecurityStateService = Mockito.mock(TokenSecurityStateService.class);
        TenantContextFilter tokenSecurityFilter = new TenantContextFilter(tenantRepository,
                null,
                tokenSecurityStateService, java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":1,"activeTenantId":1,
             "tokenSecurityVersion":"token-security-v1","iat":1}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(tokenSecurityStateService.resolveEffectiveState(eq(1L), eq(1L), eq("TENANT"), eq(1L)))
            .thenReturn(new TokenSecurityState(
                1L,
                1L,
                "TENANT",
                1L,
                "token-security-v1",
                LocalDateTime.of(1970, 1, 2, 0, 0),
                1L,
                1L
            ));

        tokenSecurityFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("token_revoked");
    }

    @Test
    void shouldRejectSessionSecurityBeforeCheckingPermissionsVersionWhenTokenRevoked() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TokenSecurityStateService tokenSecurityStateService = Mockito.mock(TokenSecurityStateService.class);
        TenantContextFilter tokenSecurityFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                tokenSecurityStateService, java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true,
                "stale-v1"
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(tokenSecurityStateService.resolveEffectiveState(eq(1L), eq(1L), eq("TENANT"), eq(1L)))
            .thenReturn(new TokenSecurityState(
                1L,
                1L,
                "TENANT",
                1L,
                "token-security-v1",
                LocalDateTime.of(2999, 1, 1, 0, 0),
                1L,
                1L
            ));

        tokenSecurityFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("token_revoked");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getSession(false)).isNull();
        verify(permissionVersionService, never()).resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L));
    }

    @Test
    void shouldRejectSessionSecurityUserWhenPermissionsVersionMismatches() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true,
                "stale-v1"
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("fresh-v2");

        installOriginalSessionFixture(request,1L,"stale-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString()).contains("authorization_refresh_required");
        assertThat(request.getSession(false)).isNotNull();
    }

    @Test
    void shouldRefreshTenantAuthorizationWithoutRenewingOriginalAuthentication() throws Exception {
        assertAuthorizationRefresh(1L);
    }

    @Test
    void shouldRefreshPlatformAuthorizationWithoutRenewingOriginalAuthentication() throws Exception {
        assertAuthorizationRefresh(null);
    }

    private void assertAuthorizationRefresh(Long tenant) throws Exception {
        assertAuthorizationRefresh(tenant, false, false);
    }

    @Test
    void shouldKeepSessionButRejectBusinessRequestWhenReloadedVersionChangesAgain() throws Exception {
        assertAuthorizationRefresh(1L, true, false);
    }

    @Test
    void shouldInvalidateSessionWhenAccountIsDisabledDuringReload() throws Exception {
        assertAuthorizationRefresh(1L, false, true);
    }

    private void assertAuthorizationRefresh(Long tenant, boolean versionRace, boolean disabled) throws Exception {
        var versions=Mockito.mock(PermissionVersionService.class);
        var refreshing=new TenantContextFilter(tenantRepository,versions,nativeFixedStrongStates(),
                java.time.Clock.systemUTC(),originalAdmission());
        var request=new MockHttpServletRequest("GET","/sys/menus/tree");
        var response=new MockHttpServletResponse();
        var initial=new MultiFactorAuthenticationToken("admin",null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),List.of());
        SecurityContextHolder.getContext().setAuthentication(initial);
        installOriginalSessionFixture(request,tenant,"stale-v1");
        var original=(MultiFactorAuthenticationToken)SecurityContextHolder.getContext().getAuthentication();
        var session=request.getSession(false);
        session.setAttribute(org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                SecurityContextHolder.getContext());
        var originalProof=original.getOriginalAuthentication();
        var current=new SecurityUser(1L,tenant,"admin",null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("current:read")),
                !disabled,true,true,true,"fresh-v2");
        refreshing.configureAuthorizationRefresh(username -> current,
                new org.springframework.security.web.context.HttpSessionSecurityContextRepository());
        when(versions.resolvePermissionsVersion(eq(1L),eq(tenant),eq(tenant==null?"PLATFORM":"TENANT"),eq(tenant)))
                .thenReturn("fresh-v2",versionRace?"fresh-v3":"fresh-v2");
        var called=new java.util.concurrent.atomic.AtomicBoolean();
        refreshing.doFilter(request,response,(req,res)->{
            called.set(true);
            var refreshed=(MultiFactorAuthenticationToken)SecurityContextHolder.getContext().getAuthentication();
            assertThat(refreshed.getOriginalAuthentication()).isEqualTo(originalProof);
            assertThat(refreshed.getAuthorities()).extracting(org.springframework.security.core.GrantedAuthority::getAuthority)
                    .contains("current:read");
            assertThat(((SecurityUser)refreshed.getDetails()).getPermissionsVersion()).isEqualTo("fresh-v2");
        });
        if (disabled) {
            assertThat(called).isFalse();
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString()).contains("token_revoked");
            assertThat(request.getSession(false)).isNull();
            return;
        }
        if (versionRace) {
            assertThat(called).isFalse();
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(response.getContentAsString()).contains("authorization_refresh_required");
            assertThat(request.getSession(false)).isSameAs(session);
            assertThat(response.getHeader("X-Authorization-Refreshed")).isNull();
            return;
        }
        assertThat(called).isTrue();
        assertThat(request.getSession(false)).isSameAs(session);
        assertThat(response.getHeader("X-Authorization-Refreshed")).isEqualTo("true");
    }

    @Test
    void shouldAllowLoginPostWhenPreviousSessionPermissionsVersionIsStale() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());

        Tenant tenant = new Tenant();
        tenant.setId(2L);
        tenant.setCode("default");
        tenant.setEnabled(true);
        when(tenantRepository.findByCode("default")).thenReturn(Optional.of(tenant));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.setParameter("tenantCode", "default");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        SecurityUser previousPrincipal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true,
                "stale-v1"
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(previousPrincipal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("fresh-v2");

        permissionsFilter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(2L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_LOGIN_PARAM);
        assertThat(request.getSession(false)).isNotNull();
        verify(permissionVersionService, never()).resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L));
    }

    @Test
    void shouldAcceptSessionSecurityUserWhenPermissionsVersionMatches() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();

        SecurityUser principal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true,
                "perm-v1"
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L), eq("TENANT"), eq(1L))).thenReturn("perm-v1");

        installOriginalSessionFixture(request,1L,"perm-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> tenantInChain.set(TenantContext.getActiveTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
    }

    @Test
    void shouldKeepSessionAndRejectNavigationWhileAuthorizationRefreshIsUnavailable() throws Exception {
        PermissionVersionService permissionVersionService = Mockito.mock(PermissionVersionService.class);
        TenantContextFilter permissionsFilter = new TenantContextFilter(tenantRepository,
                permissionVersionService,
                nativeFixedStrongStates(), java.time.Clock.systemUTC(), originalAdmission());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.setQueryString("client_id=vue-client");
        request.addHeader("Accept", "text/html");
        request.addHeader("Sec-Fetch-Mode", "navigate");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(
                1L,
                1L,
                "admin",
                "",
                List.of(),
                true,
                true,
                true,
                true,
                "stale-v1"
        );
        var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);

        when(permissionVersionService.resolvePermissionsVersion(eq(1L), eq(1L))).thenReturn("fresh-v2");

        installOriginalSessionFixture(request,1L,"stale-v1");
        permissionsFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getRedirectedUrl()).isNull();
        assertThat(response.getContentAsString()).contains("authorization_refresh_required");
    }

    @Test
    void shouldRedirectAuthorizeNavigationToLoginWhenTenantMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.setQueryString("client_id=vue-client");
        request.addHeader("Accept", "text/html");
        request.addHeader("Sec-Fetch-Mode", "navigate");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getRedirectedUrl())
                .startsWith("/login?redirect=")
                .doesNotStartWith("http://")
                .doesNotStartWith("https://");
        assertThat(response.getRedirectedUrl()).contains("error=missing_tenant");
    }

    @Test
    void shouldAcceptTenantFromIssuerPathForAuthorizationEndpoint() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setId(1L);
        tenant.setCode("default");
        tenant.setEnabled(true);
        when(tenantRepository.findByCode("default")).thenReturn(Optional.of(tenant));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/default/oauth2/authorize");
        request.setQueryString("client_id=vue-client");
        request.addHeader("Accept", "text/html");
        request.addHeader("Sec-Fetch-Mode", "navigate");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Long> tenantInChain = new AtomicReference<>();
        AtomicReference<String> sourceInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, resp) -> {
            tenantInChain.set(TenantContext.getActiveTenantId());
            sourceInChain.set(TenantContext.getTenantSource());
        });

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(tenantInChain.get()).isEqualTo(1L);
        assertThat(sourceInChain.get()).isEqualTo(TenantContext.SOURCE_ISSUER);
        assertThat(request.getSession(false).getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(1L);
    }

    @Test
    void shouldRejectSessionOrgDeptScopeWhenScopeIdMissing_withoutServerError() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "DEPT");
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(1L, 1L, "admin", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(1L);
        assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldRejectWhenOrgScopeIdNotInTenant_withoutServerError() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());
        when(orgRepo.findByIdAndTenantId(99L, 1L)).thenReturn(Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 99L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(7L, 1L, "u1", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldRejectWhenScopeTypeMismatchesUnitType_withoutServerError() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(10L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        when(orgRepo.findByIdAndTenantId(10L, 1L)).thenReturn(Optional.of(dept));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 10L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(7L, 1L, "u1", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldRejectWhenUserNotMemberOfDept_withoutServerError() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(20L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        when(orgRepo.findByIdAndTenantId(20L, 1L)).thenReturn(Optional.of(dept));
        when(userUnitRepo.existsByTenantIdAndUserIdAndUnitId(1L, 7L, 20L)).thenReturn(false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "DEPT");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 20L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(7L, 1L, "u1", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldRejectOrgDeptScopeWhenReposMissing_withoutServerError() throws Exception {
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 5L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        SecurityUser principal = new SecurityUser(7L, 1L, "u1", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
    }

    @Test
    void shouldRejectBearerOrgScopeWhenUnitInvalid_with401Not500() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5,"authorities":["ROLE_X"]}
            """));
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).contains("invalid_token");
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
    }

    @Test
    void shouldRejectRetiredBearerAndSessionWhenPairedActiveScopeMatches() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit org = new OrganizationUnit();
        org.setId(5L);
        org.setTenantId(1L);
        org.setUnitType("ORG");
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.of(org));
        when(userUnitRepo.findUnitIdsByTenantIdAndUserIdAndStatus(eq(1L), eq(3L), eq("ACTIVE")))
            .thenReturn(List.of(5L));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 5L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();
        AtomicReference<Long> scopeIdInChain = new AtomicReference<>();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
            scopeIdInChain.set(TenantContext.getActiveScopeId());
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(scopeTypeInChain.get()).isNull();
        assertThat(scopeIdInChain.get()).isNull();
    }

    @Test
    void shouldReject401WhenBearerAndSessionActiveScopeConflict() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit org5 = new OrganizationUnit();
        org5.setId(5L);
        org5.setTenantId(1L);
        org5.setUnitType("ORG");
        OrganizationUnit org7 = new OrganizationUnit();
        org7.setId(7L);
        org7.setTenantId(1L);
        org7.setUnitType("ORG");
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.of(org5));
        when(orgRepo.findByIdAndTenantId(7L, 1L)).thenReturn(Optional.of(org7));
        when(userUnitRepo.findUnitIdsByTenantIdAndUserIdAndStatus(eq(1L), eq(3L), eq("ACTIVE")))
            .thenReturn(List.of(5L, 7L));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 7L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(1L);
    }

    @Test
    void shouldReject401WhenBearerOrgPairConflictsWithSessionOrgId_notMixBearerTypeWithSessionId() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit org5 = new OrganizationUnit();
        org5.setId(5L);
        org5.setTenantId(1L);
        org5.setUnitType("ORG");
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.of(org5));
        when(userUnitRepo.findUnitIdsByTenantIdAndUserIdAndStatus(eq(1L), eq(3L), eq("ACTIVE")))
            .thenReturn(List.of(5L));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 99L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(1L);
    }

    @Test
    void shouldReject401WhenBearerOrgConflictsWithSessionScopeIdOnlyWithoutType() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit org5 = new OrganizationUnit();
        org5.setId(5L);
        org5.setTenantId(1L);
        org5.setUnitType("ORG");
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.of(org5));
        when(userUnitRepo.findUnitIdsByTenantIdAndUserIdAndStatus(eq(1L), eq(3L), eq("ACTIVE")))
            .thenReturn(List.of(5L));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 99L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
        assertThat(session.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(1L);
    }

    @Test
    void shouldRejectRetiredWhenBearerOrgMatchesSessionScopeIdOnlyWithoutType() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit org5 = new OrganizationUnit();
        org5.setId(5L);
        org5.setTenantId(1L);
        org5.setUnitType("ORG");
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.of(org5));
        when(userUnitRepo.findUnitIdsByTenantIdAndUserIdAndStatus(eq(1L), eq(3L), eq("ACTIVE")))
            .thenReturn(List.of(5L));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 5L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();
        AtomicReference<Long> scopeIdInChain = new AtomicReference<>();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
            scopeIdInChain.set(TenantContext.getActiveScopeId());
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(scopeTypeInChain.get()).isNull();
        assertThat(scopeIdInChain.get()).isNull();
    }

    @Test
    void shouldClearSessionSecurityContextOnBearerInvalidActiveScope() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());
        when(orgRepo.findByIdAndTenantId(5L, 1L)).thenReturn(Optional.empty());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":3,"activeTenantId":1,"activeScopeType":"ORG","activeScopeId":5,"authorities":["ROLE_X"]}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, "opaque-context-handle");
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
        assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNull();
    }

    @Test
    void shouldRejectOrphanBearerActiveScopeIdWithoutType_with401() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(30L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        when(orgRepo.findByIdAndTenantId(30L, 1L)).thenReturn(Optional.of(dept));
        when(userUnitRepo.existsByTenantIdAndUserIdAndUnitId(1L, 7L, 30L)).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":7,"activeTenantId":1,"activeScopeId":30}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "DEPT");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 30L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            throw new AssertionError("filter chain should not be executed");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains(TenantContextContract.ERROR_INVALID_ACTIVE_SCOPE);
    }

    @Test
    void shouldRejectRetiredSessionPairedScopeWhenBearerOmitsActiveScopeType() throws Exception {
        OrganizationUnitRepository orgRepo = Mockito.mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepo = Mockito.mock(UserUnitRepository.class);
        TenantContextFilter scopedFilter = new TenantContextFilter(tenantRepository,
                null,
                Mockito.mock(TokenSecurityStateService.class), java.time.Clock.systemUTC(), originalAdmission());
        when(tenantRepository.findLoginBlockedLifecycleStatus(anyLong())).thenReturn(Optional.empty());

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(30L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        when(orgRepo.findByIdAndTenantId(30L, 1L)).thenReturn(Optional.of(dept));
        when(userUnitRepo.existsByTenantIdAndUserIdAndUnitId(1L, 7L, 30L)).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sys/menus/tree");
        request.addHeader("Authorization", "Bearer " + jwtWithPayload("""
            {"sub":"admin","userId":7,"activeTenantId":1}
            """));
        var session = request.getSession(true);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "DEPT");
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 30L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> scopeTypeInChain = new AtomicReference<>();
        AtomicReference<Long> scopeIdInChain = new AtomicReference<>();

        scopedFilter.doFilter(request, response, (req, resp) -> {
            scopeTypeInChain.set(TenantContext.getActiveScopeType());
            scopeIdInChain.set(TenantContext.getActiveScopeId());
        });

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(scopeTypeInChain.get()).isNull();
        assertThat(scopeIdInChain.get()).isNull();
    }

    @Test
    void verifiedJwtBindsOriginalStrongSnapshotAndClearsOnExceptionalChainExit() throws Exception {
        var states=Mockito.mock(TokenSecurityStateService.class);var state=credentialState("a".repeat(64));
        when(states.resolveEffectiveState(7L,1L,"TENANT",1L)).thenReturn(state);
        var jwt=Jwt.withTokenValue("verified-signed-token").header("alg","RS256").subject("account7")
                .claim("userId",7L).claim("activeTenantId",1L).claim("activeScopeType","TENANT").claim("activeScopeId",1L)
                .claim("tokenSecurityVersion",state.tokenSecurityVersion()).claim("tokenNotBefore",Instant.EPOCH.toString()).claim("verified_factors",originalFactorClaims()).issuedAt(originalFactor().verifiedAt()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,List.of()));
        var secured=new TenantContextFilter(tenantRepository,null,states, java.time.Clock.systemUTC(), originalAdmission());
        assertThatThrownBy(()->secured.doFilter(new MockHttpServletRequest("GET","/sys/menus/tree"),new MockHttpServletResponse(),(request,response)->{
            var snapshot=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
            assertThat(snapshot.subjectId()).isEqualTo(7);assertThat(snapshot.scopeType()).isEqualTo("TENANT");assertThat(snapshot.scopeId()).isEqualTo(1L);
            assertThat(snapshot.tokenSecurityVersion()).isEqualTo(state.tokenSecurityVersion());
            throw new jakarta.servlet.ServletException("business abort");
        })).isInstanceOf(jakarta.servlet.ServletException.class);
        assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull();
    }
    @Test
    void rawBearerRoutingClaimsNeverCreateVerifiedTransactionEvidence() throws Exception {
        var states=Mockito.mock(TokenSecurityStateService.class);var state=credentialState("a".repeat(64));
        when(states.resolveEffectiveState(7L,1L,"TENANT",1L)).thenReturn(state);
        var request=new MockHttpServletRequest("GET","/sys/menus/tree");request.addHeader("Authorization","Bearer "+jwtWithPayload("{\"userId\":7,\"activeTenantId\":1,\"activeScopeType\":\"TENANT\",\"activeScopeId\":1,\"tokenSecurityVersion\":\""+state.tokenSecurityVersion()+"\",\"iat\":1791417600}"));
        var response=new MockHttpServletResponse();new TenantContextFilter(tenantRepository,null,states, java.time.Clock.systemUTC(),originalAdmission()).doFilter(request,response,(req,resp)->assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull());
        assertThat(response.getStatus()).isEqualTo(200);assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull();
    }
    @Test
    void existingAuthenticatedSessionStampProducesOriginalEvidenceButUnknownSessionIsNotAdopted() throws Exception {
        var states=Mockito.mock(TokenSecurityStateService.class);var state=credentialState("a".repeat(64));when(states.resolveEffectiveState(7L,1L,"TENANT",1L)).thenReturn(state);
        var principal=new SecurityUser(7L,1L,"account7","",List.of(),true,true,true,true);
        var proof=originalFactor();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof))));
        var secured=new TenantContextFilter(tenantRepository,null,states, java.time.Clock.systemUTC(), originalAdmission());
        var unknown=new MockHttpServletRequest("GET","/sys/menus/tree");unknown.getSession(true);
        for(int attempt=0;attempt<2;attempt++)secured.doFilter(unknown,new MockHttpServletResponse(),(req,resp)->assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull());
        assertThat(com.tiny.platform.core.oauth.security.SessionTokenSecurityState.readVersion(unknown.getSession(false),state)).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        // Separate verified-login fixture: unknown-session rejection must not restore authentication.
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof))));
        var authenticated=new MockHttpServletRequest("GET","/sys/menus/tree");var until=Instant.now().plusSeconds(300);var snapshot=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,state.tokenSecurityVersion(),Instant.EPOCH,until,until,List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST);
        authenticated.getSession(true).setMaxInactiveInterval(300);
        com.tiny.platform.core.oauth.security.SessionTokenSecurityState.stampAcceptedScope(authenticated.getSession(false),snapshot);
        com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.installVerifiedLogin(authenticated.getSession(false),proof.verifiedAt(),snapshot.authenticationUntil(),Instant.now());
        secured.doFilter(authenticated,new MockHttpServletResponse(),(req,resp)->assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current().tokenSecurityVersion()).isEqualTo(state.tokenSecurityVersion()));
        assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull();
    }
    @Test
    void resetBetweenVerifiedAdmissionAndSnapshotBindingReturnsTokenRevoked() throws Exception {
        var states=Mockito.mock(TokenSecurityStateService.class);var original=credentialState("a".repeat(64));var revoked=credentialState("b".repeat(64));
        when(states.resolveEffectiveState(7L,1L,"TENANT",1L)).thenReturn(original,revoked);
        var jwt=Jwt.withTokenValue("verified-signed-token").header("alg","RS256").subject("account7").claim("userId",7L).claim("activeTenantId",1L)
                .claim("activeScopeType","TENANT").claim("activeScopeId",1L).claim("tokenSecurityVersion",original.tokenSecurityVersion()).claim("tokenNotBefore",Instant.EPOCH.toString()).claim("verified_factors",originalFactorClaims()).issuedAt(originalFactor().verifiedAt()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,List.of()));var response=new MockHttpServletResponse();
        new TenantContextFilter(tenantRepository,null,states, java.time.Clock.systemUTC(),originalAdmission()).doFilter(new MockHttpServletRequest("GET","/sys/menus/tree"),response,(req,resp)->{throw new AssertionError("revoked chain must not run");});
        assertThat(response.getStatus()).isEqualTo(401);assertThat(response.getContentAsString()).contains("token_revoked");
        assertThat(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current()).isNull();
    }
    private TokenSecurityStateService nativeFixedStrongStates(){
        var states=Mockito.mock(TokenSecurityStateService.class);
        Mockito.when(states.resolveEffectiveState(Mockito.eq(1L),Mockito.nullable(Long.class),Mockito.anyString(),Mockito.nullable(Long.class))).thenAnswer(invocation->{Long tenant=invocation.getArgument(1);String scope=invocation.getArgument(2);Long id=invocation.getArgument(3);return new TokenSecurityState(1L,tenant,scope,id,"a".repeat(64),LocalDateTime.of(1970,1,1,0,0),1,1);});
        return states;
    }
    @Test
    void originalPlatformScopeWithoutActiveTenantReachesTargetPbacWithoutLifecycleBypass() throws Exception {
        var request=new MockHttpServletRequest("GET","/sys/tenants/16");
        installOriginalSessionFixture(request,null,null);
        var response=new MockHttpServletResponse();
        var reached=new java.util.concurrent.atomic.AtomicBoolean();
        nativeFixtureFilter().doFilter(request,response,(req,resp)->{
            reached.set(true);
            assertThat(TenantContext.getActiveScopeType()).isEqualTo("PLATFORM");
            assertThat(TenantContext.getActiveTenantId()).isNull();
            assertThat(TenantContext.getActiveScopeId()).isNull();
        });
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(reached.get()).isTrue();
        verify(tenantRepository,never()).findLoginBlockedLifecycleStatus(16L);
    }
    private TenantContextFilter nativeFixtureFilter(){return new TenantContextFilter(tenantRepository,null,nativeFixedStrongStates(),java.time.Clock.systemUTC(), originalAdmission());}
    private com.tiny.platform.identityaccess.application.model.CredentialRealmProof issuedFixtureProof(Long tenant){
        String scope=tenant==null?"PLATFORM":"TENANT";
        return new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(1,17,1,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(tenant==null?com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.PLATFORM:com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.TENANT,tenant),"FACTOR_PASSWORD",Instant.now().minusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.SECONDS),new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH));
    }
    private void installOriginalSessionFixture(MockHttpServletRequest request,Long tenant,String version){
        var proof=issuedFixtureProof(tenant);var until=Instant.now().plusSeconds(300);
        var snapshot=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(1,tenant,tenant==null?"PLATFORM":"TENANT",tenant,"a".repeat(64),Instant.EPOCH,until,until,List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST);
        var prior=SecurityContextHolder.getContext().getAuthentication();
        var authorities=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof));
        var principal=new SecurityUser(1L,tenant,"admin",null,List.of(),true,true,true,true,version);
        org.springframework.security.core.Authentication authentication;
        if(prior instanceof MultiFactorAuthenticationToken){var token=new MultiFactorAuthenticationToken("admin",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,java.util.Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),authorities);token.setOriginalAuthentication(snapshot);token.setDetails(principal);authentication=token;}
        else authentication=UsernamePasswordAuthenticationToken.authenticated(principal,null,authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        var session=request.getSession(true);session.setMaxInactiveInterval(300);session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,tenant);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,tenant==null?"PLATFORM":"TENANT");session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,tenant);
        com.tiny.platform.core.oauth.security.SessionTokenSecurityState.stampAcceptedScope(session,snapshot);
        com.tiny.platform.core.oauth.security.SessionAuthenticationLifetime.installVerifiedLogin(session,proof.verifiedAt(),until,Instant.now());
    }
    private void installOriginalBearerFixture(MockHttpServletRequest request,Long tenant,String version){
        var proof=issuedFixtureProof(tenant);
        var claims=java.util.Map.<String,Object>of("authority",proof.factorAuthority(),"verifiedAt",proof.verifiedAt().toString(),"credentialId","17","credentialGeneration","1","realmKey",proof.realm().key(),"verificationOrigin",com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()));
        var builder=Jwt.withTokenValue("already-decoded-test-jwt").header("alg","RS256").subject("admin").claim("userId",1L).claim("activeScopeType",tenant==null?"PLATFORM":"TENANT").claim("tokenSecurityVersion","a".repeat(64)).claim("tokenNotBefore",Instant.EPOCH.toString()).claim("verified_factors",List.of(claims)).issuedAt(proof.verifiedAt()).expiresAt(Instant.now().plusSeconds(300));
        if(tenant!=null)builder.claim("activeTenantId",tenant).claim("activeScopeId",tenant);
        if(version!=null)builder.claim("permissionsVersion",version);
        if(tenant==null)builder.issuer("http://localhost:9000/platform");
        var jwt=builder.build();SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof))));
    }
    private com.tiny.platform.identityaccess.application.model.CredentialRealmProof originalFactor(){return new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7,17,1,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.TENANT,1L),"FACTOR_PASSWORD",Instant.now().minusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.SECONDS),new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",1L,1L,"1",Instant.EPOCH));}
    private List<java.util.Map<String,Object>> originalFactorClaims(){var p=originalFactor();return List.of(java.util.Map.of("authority",p.factorAuthority(),"verifiedAt",p.verifiedAt().toString(),"credentialId",Long.toString(p.credentialId()),"credentialGeneration",Long.toString(p.credentialGeneration()),"realmKey",p.realm().key(),"verificationOrigin",com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.encodeOrigin(p.verificationOrigin())));}
    private TokenSecurityState credentialState(String version){return new TokenSecurityState(7L,1L,"TENANT",1L,version,LocalDateTime.of(1970,1,1,0,0),1,1);}

    private String jwtWithActiveTenantId(long tenantId) {
        return jwtWithPayload("{\"sub\":\"admin\",\"activeTenantId\":" + tenantId + "}");
    }

    private String jwtWithPayload(String payloadJson) {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".signature";
    }
}
