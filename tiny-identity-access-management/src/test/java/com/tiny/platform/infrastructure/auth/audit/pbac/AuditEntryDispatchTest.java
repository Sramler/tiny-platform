package com.tiny.platform.infrastructure.auth.audit.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.authorization.contracts.IdentityAccessOperationContracts;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Checks public service dispatch against the reviewed entry contract, without a database or grants. */
class AuditEntryDispatchTest {
    @AfterEach void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        TransactionSynchronizationManager.clear();
    }

    @ParameterizedTest
    @CsvSource({
        "platform,authorization,list", "platform,authorization,summary",
        "platform,authorization,by-event", "platform,authorization,by-user", "platform,authorization,export",
        "tenant,authorization,list", "tenant,authorization,summary",
        "tenant,authorization,by-event", "tenant,authorization,by-user", "tenant,authorization,export",
        "platform,authentication,list", "platform,authentication,summary", "platform,authentication,export",
        "tenant,authentication,list", "tenant,authentication,summary", "tenant,authentication,export"
    })
    void publicEntryUsesItsOwnConfiguredActionAndRejectsBeforeDataRead(String domain, String family, String verb) {
        boolean isPlatform = domain.equals("platform");
        Long tenantId = isPlatform ? null : 11L;
        TenantContext.setActiveScopeType(isPlatform ? "PLATFORM" : "TENANT");
        TenantContext.setActiveTenantId(tenantId);
        TenantContext.setActiveScopeId(tenantId);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new SecurityUser(7L, tenantId, "actor", null, List.of(), Set.of(), true, true, true, true, "v1"), null, List.of()));
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String point = domain + "-" + family + "-audit." + verb;
        String action = registry.requireExecutionPoint(point).action();
        assertEquals(List.of(Set.of(action)), OperationContracts.entryChecks(
            new IdentityAccessOperationContracts().modules(), point, registry).orElseThrow());

        var releases = mock(JdbcPolicyReleaseStore.class, withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17, List.of(), List.of()));
        var platform = mock(JdbcPlatformRoleGrantFence.class, withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var tenant = mock(JdbcTenantRoleGrantFence.class, withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        if (isPlatform) doThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No test authority"))
            .when(platform).execute(eq(7L), anyString(), any());
        else doThrow(new JdbcTenantRoleGrantFence.SourceRejected("No test authority"))
            .when(tenant).execute(eq(7L), eq(11L), anyString(), any());
        var named = mock(NamedParameterJdbcTemplate.class);
        var transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(invocation -> {
            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                return invocation.<TransactionCallback<Object>>getArgument(0).doInTransaction(new SimpleTransactionStatus());
            } finally {
                TransactionSynchronizationManager.clear();
            }
        });
        var clock = Clock.fixed(Instant.parse("2026-11-09T00:00:00Z"), ZoneOffset.UTC);
        Object service = family.equals("authorization")
            ? new JdbcAuthorizationAuditQueries(mock(DataSource.class), mock(PlatformTransactionManager.class),
                releases, registry, clock, ZoneOffset.UTC, Duration.ofMinutes(5), ignored -> {}, ignored -> {})
            : new JdbcAuthenticationAuditQueries(mock(DataSource.class), mock(PlatformTransactionManager.class),
                releases, registry, clock, ZoneOffset.UTC, Duration.ofMinutes(5), ignored -> {}, ignored -> {});
        ReflectionTestUtils.setField(service, "platform", platform);
        ReflectionTestUtils.setField(service, "tenant", tenant);
        ReflectionTestUtils.setField(service, "named", named);
        ReflectionTestUtils.setField(service, "transaction", transaction);

        assertThrows(AccessDeniedException.class, () -> call(service, isPlatform, verb));
        if (isPlatform) {
            verify(platform).execute(eq(7L), eq(action), any());
            verifyNoInteractions(tenant);
            verifyNoMoreInteractions(platform);
        } else {
            verify(tenant).execute(eq(7L), eq(11L), eq(action), any());
            verifyNoInteractions(platform);
            verifyNoMoreInteractions(tenant);
        }
        verifyNoInteractions(named);
    }

    private static void call(Object service, boolean platform, String verb) {
        if (service instanceof JdbcAuthorizationAuditQueries queries) {
            var domain = platform ? AuthorizationAuditQueries.Domain.PLATFORM : AuthorizationAuditQueries.Domain.TENANT;
            var query = new AuthorizationAuditQuery(null, null, null, null, null, null, null, null, null, null, null, null);
            switch (verb) {
                case "list" -> queries.list(domain, query, 0, 20);
                case "summary" -> queries.summary(domain, query);
                case "by-event" -> queries.byEvent(domain, "PBAC_DECISION", 0, 20);
                case "by-user" -> queries.byUser(domain, 7);
                case "export" -> queries.export(domain, query, null, null, rows -> rows);
                default -> throw new AssertionError("Unreviewed authorization entry");
            }
        } else {
            var queries = (JdbcAuthenticationAuditQueries) service;
            var domain = platform ? AuthenticationAuditQueries.Domain.PLATFORM : AuthenticationAuditQueries.Domain.TENANT;
            var query = new AuthenticationAuditQuery(null, null, null, null, null, null, null);
            switch (verb) {
                case "list" -> queries.list(domain, query, 0, 20);
                case "summary" -> queries.summary(domain, query);
                case "export" -> queries.export(domain, query, null, null, rows -> rows);
                default -> throw new AssertionError("Unreviewed authentication entry");
            }
        }
    }
}
