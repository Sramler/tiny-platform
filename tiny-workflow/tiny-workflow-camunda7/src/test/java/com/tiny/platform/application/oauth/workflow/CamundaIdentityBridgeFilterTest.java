package com.tiny.platform.application.oauth.workflow;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import org.camunda.bpm.engine.IdentityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CamundaIdentityBridgeFilterTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void should_use_role_codes_from_details_when_principal_is_username_in_mfa_session() throws Exception {
        IdentityService identityService = mock(IdentityService.class);
        TenantResolver tenantResolver = mock(TenantResolver.class);
        CamundaIdentityBridgeFilter filter = new CamundaIdentityBridgeFilter(identityService, tenantResolver);

        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setEnabled(true);
        user.setAccountNonExpired(true);
        user.setAccountNonLocked(true);
        user.setCredentialsNonExpired(true);

        SecurityUser securityUser = new SecurityUser(
                user,
                "",
                9L,
                List.of(new SimpleGrantedAuthority("system:org:list")),
                java.util.Set.of("ROLE_TENANT_ADMIN"),
                "perm-v1"
        );

        MultiFactorAuthenticationToken auth = new MultiFactorAuthenticationToken(
                "alice",
                null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                EnumSet.of(
                        MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,
                        MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP
                ),
                List.of(new SimpleGrantedAuthority("system:org:list"))
        );
        auth.setAuthenticated(true);
        auth.setDetails(securityUser);
        SecurityContextHolder.getContext().setAuthentication(auth);

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        when(tenantResolver.resolveTenantIds(eq(request), eq(auth))).thenReturn(List.of("9"));

        filter.doFilter(request, response, chain);

        verify(identityService).setAuthentication("alice", List.of("TENANT_ADMIN"), List.of("9"));
    }

    @Test
    void should_use_role_codes_from_security_user_principal_in_normal_session() throws Exception {
        IdentityService identityService = mock(IdentityService.class);
        TenantResolver tenantResolver = mock(TenantResolver.class);
        CamundaIdentityBridgeFilter filter = new CamundaIdentityBridgeFilter(identityService, tenantResolver);

        User user = new User();
        user.setId(8L);
        user.setUsername("bob");
        user.setEnabled(true);
        user.setAccountNonExpired(true);
        user.setAccountNonLocked(true);
        user.setCredentialsNonExpired(true);
        SecurityUser securityUser = new SecurityUser(
                user,
                "",
                11L,
                List.of(new SimpleGrantedAuthority("system:user:list")),
                java.util.Set.of("ROLE_PLATFORM_ADMIN"),
                "perm-v2"
        );

        UsernamePasswordAuthenticationToken auth = UsernamePasswordAuthenticationToken.authenticated(
                securityUser,
                "n/a",
                List.of(new SimpleGrantedAuthority("system:user:list"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);

        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        when(tenantResolver.resolveTenantIds(eq(request), eq(auth))).thenReturn(List.of("11"));

        filter.doFilter(request, response, chain);

        verify(identityService).setAuthentication("bob", List.of("PLATFORM_ADMIN"), List.of("11"));
    }

    @Test
    void mapsOnlyExplicitSignedRolesToWorkflowGroups() throws Exception {
        assertWorkflowGroups(Map.of("roles", List.of("ROLE_REVIEWER")), List.of("REVIEWER"));
        assertWorkflowGroups(Map.of("roleCodes", List.of("ROLE_OLD")), List.of("OLD"));
        assertWorkflowGroups(Map.of("roles", List.of("ROLE_REVIEWER"), "roleCodes", List.of("ROLE_OLD")),
                List.of("REVIEWER"));
        assertWorkflowGroups(Map.of("roles", List.of(), "roleCodes", List.of("ROLE_OLD")), List.of());
        assertWorkflowGroups(Map.of("roles", "malformed", "roleCodes", List.of("ROLE_OLD")), List.of());
        assertWorkflowGroups(Map.of("authorities", List.of("ROLE_ADMIN", "system:user:list")), List.of());
    }

    @Test
    void nativeBearerWithoutUsernameCannotUseItsOidcSubjectAsAnEngineUser() {
        var identity = mock(IdentityService.class);
        var filter = new CamundaIdentityBridgeFilter(identity, mock(TenantResolver.class));
        var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject("alice").claim("userId", 7L).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(),
                new MockHttpServletResponse(), new MockFilterChain()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(identity, org.mockito.Mockito.never()).setAuthentication(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList());
    }

    private void assertWorkflowGroups(Map<String, Object> claims, List<String> expected) throws Exception {
        var identityService = mock(IdentityService.class);
        var resolver = mock(TenantResolver.class);
        var filter = new CamundaIdentityBridgeFilter(identityService, resolver);
        var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject("opaque-oidc-subject")
                .claim("userId", 7L).claim("username", "alice")
                .claims(values -> values.putAll(claims)).build();
        var auth = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("system:user:list")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        var request = new MockHttpServletRequest();
        when(resolver.resolveTenantIds(request, auth)).thenReturn(List.of("9"));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        verify(identityService).setAuthentication("alice", expected, List.of("9"));
        verify(identityService).clearAuthentication();
    }
}
