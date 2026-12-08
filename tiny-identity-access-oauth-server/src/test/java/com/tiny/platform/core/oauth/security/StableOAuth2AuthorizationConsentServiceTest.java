package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class StableOAuth2AuthorizationConsentServiceTest {
    @AfterEach
    void clearContexts() {
        SecurityContextHolder.clearContext();
        AuthorizationServerContextHolder.resetContext();
    }

    @Test
    void writesStableIdentityAndExactIssuerAcrossRename() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(mock(Connection.class));
        var admission = mock(CredentialAuthenticationAcceptance.class);
        var clock = Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC);
        var original = mock(VerifiedCredentialContext.Snapshot.class);
        when(original.kind()).thenReturn(VerifiedCredentialContext.Kind.REQUEST);
        when(original.subjectId()).thenReturn(17L);
        when(admission.lockOriginalWithinTransaction(original)).thenReturn(clock.instant().plusSeconds(60));
        var server = mock(AuthorizationServerContext.class);
        when(server.getIssuer()).thenReturn("https://issuer.example/tenant");
        AuthorizationServerContextHolder.setContext(server);
        var token = mock(MultiFactorAuthenticationToken.class);
        when(token.isAuthenticated()).thenReturn(true);
        when(token.getOriginalAuthentication()).thenReturn(original);
        when(token.getName()).thenReturn("old-name", "new-name");
        SecurityContextHolder.getContext().setAuthentication(token);
        var service = new StableOAuth2AuthorizationConsentService(jdbc, JsonMapper.builder().build(), admission,
            new DataSourceTransactionManager(dataSource), clock);

        service.save(OAuth2AuthorizationConsent.withId("client-row", "old-name").scope("profile").build());
        service.save(OAuth2AuthorizationConsent.withId("client-row", "new-name").scope("profile").build());
        when(server.getIssuer()).thenReturn("https://issuer.example/Tenant");
        service.save(OAuth2AuthorizationConsent.withId("client-row", "new-name").scope("profile").build());
        assertThatThrownBy(() -> service.findById("client-row", "old-name"))
            .isInstanceOf(OAuth2AuthenticationException.class);

        verify(jdbc, times(2)).update(contains("INSERT INTO oauth2_issuer_subject_consent"),
            aryEqBytes("https://issuer.example/tenant"), eq("client-row"), eq(17L), eq("[\"SCOPE_profile\"]"), eq("[\"SCOPE_profile\"]"));
        verify(jdbc).update(contains("INSERT INTO oauth2_issuer_subject_consent"),
            aryEqBytes("https://issuer.example/Tenant"), eq("client-row"), eq(17L), eq("[\"SCOPE_profile\"]"), eq("[\"SCOPE_profile\"]"));
        verify(admission, times(3)).lockOriginalWithinTransaction(original);
    }

    private static byte[] aryEqBytes(String issuer) {
        return org.mockito.AdditionalMatchers.aryEq(issuer.getBytes(StandardCharsets.UTF_8));
    }
}
