package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DelegationAdmittedCredentialLifetimeTest {
    private static final Instant NOW = Instant.parse("2026-12-06T13:35:19Z");
    private static final Duration FRESHNESS = Duration.ofMinutes(30);
    private static final String EXPORT_WORKER = "export-worker";
    private static final DelegationAuthority.Binding EXPORT_SUBMIT = binding("platform:export:submit");
    private static final DelegationAuthority.Binding EXPORT_DOWNLOAD = binding("platform:export:download");

    @Test
    void admittedLifetimeRequiresOneOptedInOwnerForEveryBindingAndTheExactWorkload() {
        var export = mock(DelegationResourceResolver.class);
        when(export.usesAdmittedCredentialLifetime(EXPORT_WORKER)).thenReturn(true);
        var bindings = List.of(EXPORT_SUBMIT, EXPORT_DOWNLOAD);
        var owners = Map.of(EXPORT_SUBMIT.action(), export, EXPORT_DOWNLOAD.action(), export);

        assertTrue(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(bindings, owners, EXPORT_WORKER));
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(List.of(), owners, EXPORT_WORKER));
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(bindings, owners, null));
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(bindings, owners, "demo-generator"));
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(
                bindings, Map.of(EXPORT_SUBMIT.action(), export), EXPORT_WORKER));

        var anotherOwner = mock(DelegationResourceResolver.class);
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(
                bindings, Map.of(EXPORT_SUBMIT.action(), export, EXPORT_DOWNLOAD.action(), anotherOwner), EXPORT_WORKER));
        when(anotherOwner.usesAdmittedCredentialLifetime(EXPORT_WORKER)).thenReturn(true);
        assertFalse(JdbcDelegationCurrentAuthority.usesAdmittedCredentialLifetime(
                bindings, Map.of(EXPORT_SUBMIT.action(), export, EXPORT_DOWNLOAD.action(), anotherOwner), EXPORT_WORKER));
    }

    @Test
    void onlyOptedInDelegationCanUseVerifiedFactorBeyondExtraFreshnessWindow() {
        var originalVerification = NOW.minus(Duration.ofMinutes(40));
        var expiredRecency = RecentAuthenticationFacts.evaluateVerifiedAt(originalVerification, NOW, FRESHNESS);
        var unknown = RecentAuthenticationFacts.evaluateVerifiedAt(null, NOW, FRESHNESS);

        assertNull(JdbcDelegationCurrentAuthority.authenticatedAt(expiredRecency, unknown, false));
        assertNull(JdbcDelegationCurrentAuthority.authenticatedAt(unknown, expiredRecency, false));
        assertEquals(originalVerification, JdbcDelegationCurrentAuthority.authenticatedAt(expiredRecency, unknown, true));
        assertEquals(originalVerification, JdbcDelegationCurrentAuthority.authenticatedAt(unknown, expiredRecency, true));
        assertNull(JdbcDelegationCurrentAuthority.authenticatedAt(unknown, unknown, true));

        var recentVerification = NOW.minus(Duration.ofMinutes(15));
        var recent = RecentAuthenticationFacts.evaluateVerifiedAt(recentVerification, NOW, FRESHNESS);
        assertEquals(recentVerification, JdbcDelegationCurrentAuthority.authenticatedAt(recent, unknown, false));
        assertEquals(recentVerification, JdbcDelegationCurrentAuthority.authenticatedAt(unknown, recent, false));
    }

    private static DelegationAuthority.Binding binding(String action) {
        return new DelegationAuthority.Binding(1L, "PLATFORM", null, action, "native-export-job",
                "owned-test-job", "0", "a".repeat(64));
    }
}
