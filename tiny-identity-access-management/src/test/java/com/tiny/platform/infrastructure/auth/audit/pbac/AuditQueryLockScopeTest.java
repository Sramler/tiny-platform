package com.tiny.platform.infrastructure.auth.audit.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public query services and real query compiler/transaction; JDBC transport is substituted. */
class AuditQueryLockScopeTest {
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void pageAndSummaryLockOnlyTheirFilteredContributorsWithoutACatalogueSizeLimit(boolean authentication) {
        var f = new Fixture(authentication);
        f.asActor(() -> {
            assertEquals(25_001, f.page());
            assertEquals(25_001, f.summary());
        });
        verify(f.jdbc, times(2)).queryForList("SELECT lifecycle_status FROM tenant WHERE id=? FOR SHARE", String.class, 21L);
        verifyNoMoreInteractions(f.jdbc);
        assertEquals(2, f.transactions.commits);
        assertEquals(2, f.audit.size());
        assertTrue(f.sql.stream().filter(s -> s.startsWith("SELECT DISTINCT")).allMatch(s ->
            s.contains("a.tenant_id=:owner") && s.contains("a.owner_lifecycle IN") && s.contains("WHERE (") && !s.contains("10001")));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void currentOwnerDriftRejectsBeforeCountingOrReturningAuditRows(boolean authentication) {
        var f = new Fixture(authentication);
        when(f.jdbc.queryForList(anyString(), eq(String.class), eq(21L))).thenReturn(List.of("DECOMMISSIONED"));
        f.asActor(() -> {
            var failure = assertThrows(ResponseStatusException.class, f::page);
            assertEquals(409, failure.getStatusCode().value());
        });
        verify(f.named, never()).queryForObject(anyString(), anyMap(), eq(Long.class));
        verify(f.named, never()).query(anyString(), anyMap(), any(RowMapper.class));
        assertTrue(f.audit.isEmpty());
        assertEquals(1, f.transactions.rollbacks);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void revokedCurrentSourceStillStopsDiscoveryAndDataReads(boolean authentication) {
        var f = new Fixture(authentication);
        doThrow(new JdbcPlatformRoleGrantFence.SourceRejected("Revoked"))
            .when(f.sources).execute(eq(7L), anyString(), any());
        f.asActor(() -> assertThrows(AccessDeniedException.class, f::page));
        verifyNoInteractions(f.named, f.jdbc);
        assertEquals(1, f.transactions.rollbacks);
    }

    @Test void moreThanTenThousandActualContributorsAreReadInBoundedKeysetBatches() {
        var jdbc = mock(JdbcTemplate.class);
        var named = mock(NamedParameterJdbcTemplate.class);
        var seen = new ArrayList<Long>();
        when(named.queryForList(anyString(), anyMap())).thenAnswer(call -> {
            Map<String,Object> values = call.getArgument(1);
            long after = ((Number) values.get("auditOwnerAfter")).longValue();
            int batch = ((Number) values.get("auditOwnerBatch")).intValue();
            assertEquals(256, batch);
            return LongStream.rangeClosed(after + 1, Math.min(10_005, after + batch))
                .mapToObj(id -> Map.<String,Object>of("tenant_id", id, "owner_lifecycle", "ACTIVE")).toList();
        });
        when(jdbc.queryForList(anyString(), eq(String.class), anyLong())).thenAnswer(call -> {
            seen.add(call.getArgument(2)); return List.of("ACTIVE");
        });
        new TransactionTemplate(new Transactions()).execute(tx -> {
            AuditTenantRows.lockContributors(jdbc, named, "audit_view a", "a.event_type=:event", Map.of("event", "LOGIN"), () -> {});
            return null;
        });
        assertEquals(LongStream.rangeClosed(1, 10_005).boxed().toList(), seen);
        verify(named, times(40)).queryForList(anyString(), anyMap());
    }

    @Test void concurrentLifecycleChangeBetweenDiscoveryAndCurrentLockCannotReturnTheSnapshot() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var named = mock(NamedParameterJdbcTemplate.class);
        var discovered = new CountDownLatch(1);
        var changed = new CountDownLatch(1);
        var current = new AtomicReference<>("ACTIVE");
        when(named.queryForList(anyString(), anyMap())).thenAnswer(call -> {
            discovered.countDown();
            assertTrue(changed.await(5, TimeUnit.SECONDS));
            return List.of(Map.of("tenant_id", 21L, "owner_lifecycle", "ACTIVE"));
        });
        when(jdbc.queryForList(anyString(), eq(String.class), eq(21L))).thenAnswer(call -> List.of(current.get()));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var writer = executor.submit(() -> {
                assertTrue(discovered.await(5, TimeUnit.SECONDS));
                current.set("DECOMMISSIONED"); changed.countDown(); return null;
            });
            var tx = new Transactions();
            assertThrows(ResponseStatusException.class, () -> new TransactionTemplate(tx).execute(status -> {
                AuditTenantRows.lockContributors(jdbc, named, "audit_view a", "TRUE", Map.of(), () -> {});
                fail("Drift must stop the query callback"); return null;
            }));
            writer.get(5, TimeUnit.SECONDS);
            assertEquals(1, tx.rollbacks);
        } finally { changed.countDown(); }
    }

    private static final class Transactions extends AbstractPlatformTransactionManager {
        int commits, rollbacks;
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object tx, TransactionDefinition definition) {}
        protected void doCommit(DefaultTransactionStatus status) { commits++; }
        protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }

    private static final class Fixture {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
        final JdbcPlatformRoleGrantFence sources = mock(JdbcPlatformRoleGrantFence.class, withSettings().mockMaker(MockMakers.INLINE));
        final Transactions transactions = new Transactions();
        final List<PbacExecutionService.AuditRecord> audit = new ArrayList<>();
        final List<String> sql = new ArrayList<>();
        final Object service;

        @SuppressWarnings("unchecked") Fixture(boolean authentication) {
            var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
            var releases = mock(JdbcPolicyReleaseStore.class, withSettings().mockMaker(MockMakers.INLINE));
            when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17, List.of(), List.of()));
            when(sources.execute(eq(7L), anyString(), any())).thenAnswer(call -> {
                String action = call.getArgument(1); var operation = registry.requireAction(action);
                var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
                var codec = new PolicyReleaseCodec();
                var source = new PolicyModel.SourceAuthorization("source", scope, action, operation.resourceType(), List.of());
                var grant = new PlatformRoleGrantReader.GrantView(1, 2, 3, action, NOW.minusSeconds(1), NOW.plusSeconds(60), 4,
                    new String(codec.encodeCondition(new PolicyModel.Constant(true)), StandardCharsets.UTF_8),
                    new String(codec.encodeSourceAuthorization(source), StandardCharsets.UTF_8));
                return call.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2)
                    .apply(new JdbcPlatformRoleGrantFence.Sources(List.of(grant), NOW, NOW.plusSeconds(60)));
            });
            when(named.queryForList(anyString(), anyMap())).thenAnswer(call -> {
                String statement = call.getArgument(0); sql.add(statement);
                if (statement.startsWith("SELECT DISTINCT")) return List.of(Map.of("tenant_id", 21L, "owner_lifecycle", "ACTIVE"));
                return List.of(Map.of("event_type", "LOGIN", "result", "SUCCESS", "amount", 25_001L, "source_rejected", 0L));
            });
            when(named.queryForObject(anyString(), anyMap(), eq(Long.class))).thenReturn(25_001L);
            when(named.query(anyString(), anyMap(), any(RowMapper.class))).thenReturn(List.of());
            when(jdbc.queryForList(anyString(), eq(String.class), eq(21L))).thenReturn(List.of("ACTIVE"));
            service = authentication
                ? new JdbcAuthenticationAuditQueries(mock(DataSource.class), transactions, releases, registry, CLOCK, ZoneOffset.UTC, Duration.ofMinutes(5), audit::add, ignored -> {})
                : new JdbcAuthorizationAuditQueries(mock(DataSource.class), transactions, releases, registry, CLOCK, ZoneOffset.UTC, Duration.ofMinutes(5), audit::add, ignored -> {});
            ReflectionTestUtils.setField(service, "platform", sources);
            ReflectionTestUtils.setField(service, "jdbc", jdbc);
            ReflectionTestUtils.setField(service, "named", named);
        }
        void asActor(Runnable run) {
            TenantContext.clear(); TenantContext.setActiveScopeType("PLATFORM");
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new SecurityUser(7L, null, "actor", null, List.of(), Set.of(), true, true, true, true, "v1"), null, List.of()));
            try { run.run(); } finally { TenantContext.clear(); SecurityContextHolder.clearContext(); }
        }
        long page() {
            if (service instanceof JdbcAuthenticationAuditQueries q)
                return q.list(AuthenticationAuditQueries.Domain.PLATFORM, new AuthenticationAuditQuery(21L, null, null, null, null, null, null), 0, 1).total();
            return ((JdbcAuthorizationAuditQueries) service).list(AuthorizationAuditQueries.Domain.PLATFORM, query(), 0, 1).total();
        }
        long summary() {
            if (service instanceof JdbcAuthenticationAuditQueries q)
                return q.summary(AuthenticationAuditQueries.Domain.PLATFORM, new AuthenticationAuditQuery(21L, null, null, null, null, null, null)).totalCount();
            return ((JdbcAuthorizationAuditQueries) service).summary(AuthorizationAuditQueries.Domain.PLATFORM, query()).totalCount();
        }
        AuthorizationAuditQuery query() { return new AuthorizationAuditQuery(21L, null, null, null, null, null, null, null, null, null, null, null); }
    }
}
