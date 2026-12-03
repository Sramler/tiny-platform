package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuTransactionFreshnessTest {
    @org.junit.jupiter.api.BeforeEach void principal(){org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7","",List.of()));}
    @org.junit.jupiter.api.AfterEach void clearPrincipal(){org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void expiredOwnedSnapshotIsDeniedBeforeConstructionWithoutRecompiling(long elapsedMillis) {
        Instant deadline = Instant.parse("2026-10-10T01:00:00Z");
        var registry = mock(OperationRegistry.class);
        var release = mock(PolicyRelease.class);
        var bundle = mock(PolicyBundle.class);
        var transaction = new MenuTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), registry,
                Clock.fixed(deadline.plusMillis(elapsedMillis), ZoneOffset.UTC), ZoneOffset.UTC,
                Duration.ofMinutes(5), record -> { throw new AssertionError("Expired source cannot be allowed"); });
        var context = new MenuTransaction.Context(7L, 11L, "navigation", "read", release, bundle,
                new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11"), List.of(), Map.of(), deadline,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var expired = assertThrows(AuthorizationDeniedException.class,
            () -> transaction.authorize(context, "tree", "12", Map.of(), Map.of()));
        var rejection = assertInstanceOf(TinyObjectAuthorizationManager.Rejected.class, expired.getAuthorizationResult());
        assertEquals("AUTHORIZATION_SNAPSHOT_STALE", rejection.decision().reason());
        var write = new MenuTransaction.Context(7L, 11L, "carrier", "update", release, bundle,
            context.scope(), List.of(), Map.of(), deadline, context.registry());
        assertThrowsExactly(AccessDeniedException.class, () -> transaction.fresh(write));
        verifyNoInteractions(release, bundle, registry);
    }
    @org.junit.jupiter.api.Test
    void repeatedObjectChecksReuseTheSameOwnedBundleWithoutRecompilingTheRelease() {
        Instant now = Instant.parse("2026-10-10T01:00:00Z");
        var registry = new OperationRegistry(List.of(
                com.tiny.platform.testsupport.OperationConfigurationFixture.load()
                        .requireExecutionPoints(Set.of("menu.navigation.structural", "menu.navigation.tree"))));
        var release = mock(PolicyRelease.class);
        when(release.epoch()).thenReturn(1L);
        var bundle = spy(new PolicyBundle(1, List.of(), registry, Set.of(), List.of()));
        var audited = new ArrayList<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>();
        var transaction = new MenuTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), registry, Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC,
                Duration.ofMinutes(5), audited::add);
        var context = new MenuTransaction.Context(7L, 11L, "navigation", "read", release, bundle,
                new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11"), List.of(), Map.of(), now.plusSeconds(1),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
        for (String target : List.of("12", "13")) {
            assertThatThrownBy(() -> transaction.authorize(context, "tree", target, Map.of(), Map.of()))
                    .isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        }
        verify(release, never()).compile(any(), any());
        verify(bundle, times(2)).candidates(any());
        org.assertj.core.api.Assertions.assertThat(audited).hasSize(2);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

}
