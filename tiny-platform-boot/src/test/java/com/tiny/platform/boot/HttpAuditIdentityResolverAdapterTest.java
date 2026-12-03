package com.tiny.platform.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationProviderType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class HttpAuditIdentityResolverAdapterTest {
    private final HttpAuditIdentityResolverAdapter resolver = new HttpAuditIdentityResolverAdapter();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void readsSessionPrincipalAndPrefersThreadTenant() {
        SecurityUser principal = new SecurityUser(8L, 12L, "alice", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, "n/a", List.of()));

        assertThat(resolver.currentUserId()).isEqualTo("8");
        assertThat(resolver.currentActiveTenantId()).isEqualTo(12L);
        TenantContext.setActiveTenantId(9L);
        assertThat(resolver.currentActiveTenantId()).isEqualTo(9L);
    }

    @Test
    void readsStableIdentityFromAuthenticatedMfaDetails() {
        SecurityUser details = new SecurityUser(8L, 14L, "alice", "", List.of(), true, true, true, true);
        MultiFactorAuthenticationToken authentication = new MultiFactorAuthenticationToken(
                "alice", null, AuthenticationProviderType.LOCAL, AuthenticationFactorType.PASSWORD, List.of());
        authentication.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        assertThat(resolver.currentUserId()).isEqualTo("8");
        assertThat(resolver.currentActiveTenantId()).isEqualTo(14L);
    }

    @Test
    void readsSignedUserIdEvenWhenSubjectAndAliasesDiffer() {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject("123")
                .claim("userId", 7L)
                .claim("user_id", "42")
                .claim(TenantContextContract.ACTIVE_TENANT_ID_CLAIM, 23L)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of()));
        assertThat(resolver.currentUserId()).isEqualTo("7");
        assertThat(resolver.currentActiveTenantId()).isEqualTo(23L);
    }

    @Test
    void missingUserIdDoesNotUseJwtSubjectUsernameOrPrivateAliases() {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("123")
                .claim("username", "456").claim("user_id", "7").claim("uid", "8").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        assertThat(resolver.currentUserId()).isNull();
    }

    @Test
    void pendingMfaWithDetailsDoesNotAttributeRequestToUser() {
        var pending = new MultiFactorAuthenticationToken(
                "alice", null, AuthenticationProviderType.LOCAL, AuthenticationFactorType.PASSWORD);
        pending.setDetails(new SecurityUser(8L, 14L, "alice", "", List.of(), true, true, true, true));
        SecurityContextHolder.getContext().setAuthentication(pending);
        assertThat(resolver.currentUserId()).isNull();
    }
}
