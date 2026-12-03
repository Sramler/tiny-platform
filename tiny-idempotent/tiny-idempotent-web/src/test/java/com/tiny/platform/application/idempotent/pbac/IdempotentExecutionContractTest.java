package com.tiny.platform.application.idempotent.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.authorization.contracts.IdempotentOperationContracts;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.idempotent.metrics.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real public services and their PEP/query compiler; only source and SQL transport are substituted. */
class IdempotentExecutionContractTest {
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final PolicyModel.Scope SCOPE = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
    private static final List<ExecutionContract.Module> MODULES = List.copyOf(new IdempotentOperationContracts().modules());
    private static final OperationRegistry REGISTRY = configuredRegistry();

    @Test void allThirteenReviewedEntriesResolveOnlyTheirCurrentConfiguredAction() {
        var points = MODULES.stream().flatMap(m -> m.operations().stream()).flatMap(c -> c.executionPoints().stream()).toList();
        assertEquals(13, points.size());
        OperationContracts.validateEntryChecks(MODULES);
        for (String point : points) {
            assertEquals(List.of(Set.of(REGISTRY.requireExecutionPoint(point).action())),
                OperationContracts.entryChecks(MODULES, point, REGISTRY).orElseThrow(), point);
        }
    }

    @TestFactory Stream<DynamicTest> eachPublicEntryUsesItsDeclaredActionAndRejectsRevokedSource() {
        return MODULES.stream().flatMap(m -> m.operations().stream()).flatMap(c -> c.executionPoints().stream()).sorted()
            .map(point -> DynamicTest.dynamicTest(point, () -> {
                var fixture = new Fixture(point);
                fixture.asActor(() -> {
                    fixture.invoke(point, 42);
                    assertEquals(1, fixture.decisions.size());
                    assertEquals(point, fixture.decisions.getFirst().invocation().executionPoint());
                    assertEquals(PolicyModel.Outcome.ALLOW, fixture.decisions.getFirst().decision().outcome());
                    assertEquals(1, fixture.transactions.commits);
                    verify(fixture.sources).execute(eq(15L), eq(REGISTRY.requireExecutionPoint(point).action()), any());
                    doThrow(new JdbcPlatformRoleGrantFence.SourceRejected("Source revoked"))
                        .when(fixture.sources).execute(eq(15L), anyString(), any());
                    assertThrows(AccessDeniedException.class, () -> fixture.invoke(point, 42));
                    assertEquals(1, fixture.decisions.size(), "Revocation cannot fabricate a new object ALLOW");
                    assertEquals(1, fixture.transactions.rollbacks);
                });
            }));
    }

    @Test void ruleUpdatePreservesObjectRangeAndCannotWriteAnOutsideObject() {
        var fixture = new Fixture("idempotent-console.rule.update");
        fixture.condition = new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id"), new PolicyModel.Text("42"));
        fixture.asActor(() -> {
            fixture.invoke("idempotent-console.rule.update", 42);
            clearInvocations(fixture.jdbc);
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> fixture.invoke("idempotent-console.rule.update", 43));
            verify(fixture.jdbc, never()).update(anyString(), any(Object[].class));
            assertEquals(1, fixture.mutations.size());
        });
    }

    @Test void explicitMetricDenialStopsTheAggregateRead() {
        var fixture = new Fixture("idempotent-metrics.summary");
        String action = REGISTRY.requireExecutionPoint("idempotent-metrics.summary").action();
        fixture.useMetricsRelease(new PolicyRelease(2, List.of(
            new PolicyModel.Policy("deny", SCOPE, action, "idempotent-metrics-selection", PolicyModel.Effect.DENY,
                new PolicyModel.Constant(true), Set.of())), List.of()));
        fixture.asActor(() -> assertThrows(PbacExecutionService.AuthorizationRejected.class,
            () -> fixture.invoke("idempotent-metrics.summary", 42)));
        verify(fixture.releases).readValidatedActiveForExecution(REGISTRY, Set.of());
        verify(fixture.releases, never()).readActiveForExecution();
        verifyNoInteractions(fixture.metrics);
    }

    @Test void workbenchGrantReadsOnlyGlobalSummaryAndRanking() {
        var fixture = new Fixture("idempotent-metrics.top-scopes");
        var global = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "globalAggregate");
        var view = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "view");
        fixture.condition = new PolicyModel.All(List.of(
            new PolicyModel.Equal(global, new PolicyModel.Flag(true)),
            new PolicyModel.Any(List.of(new PolicyModel.Equal(view, new PolicyModel.Text("summary")),
                new PolicyModel.Equal(view, new PolicyModel.Text("top-scopes"))))));
        when(fixture.jdbc.queryForList(anyString(), eq(String.class), eq(21L))).thenReturn(List.of("ACTIVE"));
        fixture.asActor(() -> {
            assertNotNull(fixture.metricQueries.summary(null));
            assertNotNull(fixture.metricQueries.topScopes(null, 10));
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> fixture.metricQueries.mq(null));
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> fixture.metricQueries.summary(21L));
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> fixture.metricQueries.topScopes(21L, 10));
        });
        verify(fixture.metrics).snapshot(null);
        verify(fixture.metrics).topScopesWithWindow(10, null);
        verifyNoMoreInteractions(fixture.metrics);
    }

    @Test void listLocksOnlyTheAuthorizedPageEvenWhenTheTableContainsMoreThanTenThousandRows() {
        var fixture = new Fixture("idempotent-console.rule.read");
        fixture.condition = new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id"), new PolicyModel.Text("42"));
        var row = ruleListRow(42, "scene");
        when(fixture.named.queryForObject(anyString(), anyMap(), eq(Long.class))).thenReturn(25_001L);
        when(fixture.named.queryForList(anyString(), anyMap())).thenReturn(List.of(row));
        when(fixture.jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(row));
        fixture.asActor(() -> {
            var page = fixture.console.list(IdempotentConsoleCommands.Kind.RULE, 0, 1);
            assertEquals(25_001, page.totalElements());
            assertEquals(List.of(row), page.content());
            assertEquals(2, fixture.decisions.size());
            assertEquals("42", fixture.decisions.getFirst().invocation().resourceId());
            assertEquals("QUERY_FILTER_REQUIRED", fixture.decisions.getLast().decision().reason());
        });
        verify(fixture.jdbc).queryForList(contains("WHERE r.id=? AND CAST(r.id AS BINARY)=CAST(? AS BINARY) FOR SHARE"), eq("42"), eq("42"));
        verifyNoMoreInteractions(fixture.jdbc);
        verify(fixture.named).queryForObject(contains("WHERE"), anyMap(), eq(Long.class));
    }

    @TestFactory Stream<DynamicTest> recordAndBlacklistPagesRecheckTheirOwnCurrentFacts() {
        return Stream.of(IdempotentConsoleCommands.Kind.RECORD, IdempotentConsoleCommands.Kind.BLACKLIST)
            .map(kind -> DynamicTest.dynamicTest(kind.name(), () -> {
                var fixture = new Fixture(kind.point("read"));
                Map<String,Object> row = kind == IdempotentConsoleCommands.Kind.RECORD
                    ? Map.of("key", "CaseSensitive-Key", "state", "FAILED", "createdAt", NOW, "expireAt", NOW.plusSeconds(60))
                    : Map.of("id", 42L, "keyPattern", "test:*", "reason", "test", "createdAt", NOW);
                when(fixture.named.queryForList(anyString(), anyMap())).thenReturn(List.of(row));
                when(fixture.jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(row));
                fixture.asActor(() -> {
                    assertEquals(List.of(row), fixture.console.list(kind, 0, 10).content());
                    assertEquals(kind.point("read"), fixture.decisions.getFirst().invocation().executionPoint());
                    assertEquals(PolicyModel.Outcome.ALLOW, fixture.decisions.getFirst().decision().outcome());
                });
            }));
    }

    @Test void selectedObjectChangedBeforeItsLockRejectsTheWholePage() {
        var fixture = new Fixture("idempotent-console.rule.read");
        when(fixture.named.queryForList(anyString(), anyMap())).thenReturn(List.of(ruleListRow(42, "before")));
        when(fixture.jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(ruleListRow(42, "after")));
        fixture.asActor(() -> {
            var failure = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> fixture.console.list(IdempotentConsoleCommands.Kind.RULE, 0, 10));
            assertEquals(409, failure.getStatusCode().value());
            assertTrue(fixture.decisions.isEmpty());
            assertEquals(1, fixture.transactions.rollbacks);
        });
    }

    @Test void finalObjectDecisionDoesNotTrustAnOutOfRangeSqlResult() {
        var fixture = new Fixture("idempotent-console.rule.read");
        fixture.condition = new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id"), new PolicyModel.Text("42"));
        var outside = ruleListRow(43, "outside");
        when(fixture.named.queryForList(anyString(), anyMap())).thenReturn(List.of(outside));
        when(fixture.jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(outside));
        fixture.asActor(() -> {
            assertThrows(PbacExecutionService.AuthorizationRejected.class,
                () -> fixture.console.list(IdempotentConsoleCommands.Kind.RULE, 0, 10));
            assertEquals(1, fixture.decisions.size());
            assertNotEquals(PolicyModel.Outcome.ALLOW, fixture.decisions.getFirst().decision().outcome());
            assertEquals(1, fixture.transactions.rollbacks);
        });
    }

    private static Map<String,Object> ruleListRow(long id, String scene) {
        return Map.of("id", id, "scope", "test", "scene", scene, "bizCode", "business", "enabled", true,
            "ttlSeconds", 60, "createdAt", NOW, "updatedAt", NOW);
    }

    private static final class Transactions extends AbstractPlatformTransactionManager {
        int commits, rollbacks;
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object tx, TransactionDefinition definition) {}
        protected void doCommit(DefaultTransactionStatus status) { commits++; }
        protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }

    private static final class Fixture {
        final Transactions transactions = new Transactions();
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
        final JdbcPlatformRoleGrantFence sources = mock(JdbcPlatformRoleGrantFence.class, withSettings().mockMaker(MockMakers.INLINE));
        final JdbcPolicyReleaseStore releases = mock(JdbcPolicyReleaseStore.class, withSettings().mockMaker(MockMakers.INLINE));
        final IdempotentMetricsService metrics = mock(IdempotentMetricsService.class);
        final List<PbacExecutionService.AuditRecord> decisions = new ArrayList<>();
        final List<PbacIdempotentConsole.Mutation> mutations = new ArrayList<>();
        final PbacIdempotentConsole console;
        final PbacIdempotentMetricsQueries metricQueries;
        PolicyModel.Condition condition = new PolicyModel.Constant(true);

        Fixture(String point) {
            var initial = new PolicyRelease(1, List.of(), List.of());
            when(releases.readActiveForExecution()).thenReturn(initial);
            useMetricsRelease(initial);
            when(sources.execute(eq(15L), anyString(), any())).thenAnswer(invocation -> {
                String action = invocation.getArgument(1);
                var operation = REGISTRY.requireAction(action);
                var codec = new PolicyReleaseCodec();
                var source = new PolicyModel.SourceAuthorization("source", SCOPE, action, operation.resourceType(), List.of());
                var grant = new PlatformRoleGrantReader.GrantView(1, 2, 3, action, NOW.minusSeconds(1), NOW.plusSeconds(60), 4,
                    new String(codec.encodeCondition(condition), StandardCharsets.UTF_8),
                    new String(codec.encodeSourceAuthorization(source), StandardCharsets.UTF_8));
                Function<JdbcPlatformRoleGrantFence.Sources, Object> callback = invocation.getArgument(2);
                return callback.apply(new JdbcPlatformRoleGrantFence.Sources(List.of(grant), NOW, NOW.plusSeconds(60)));
            });
            when(jdbc.queryForList(anyString())).thenReturn(List.of());
            when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(invocation -> {
                Object id = invocation.getArgument(1);
                return List.of(Map.of("id", id.toString(), "scope", "test", "scene", "scene", "biz_code", "business",
                    "enabled", true, "ttl_seconds", 60, "state", "FAILED", "key_pattern", "key", "reason", "test"));
            });
            when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
            when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(invocation -> {
                KeyHolder holder = invocation.getArgument(1);
                holder.getKeyList().add(new HashMap<>(Map.of("id", 42L)));
                return 1;
            });
            when(named.queryForObject(anyString(), anyMap(), eq(Long.class))).thenReturn(0L);
            when(named.queryForList(anyString(), anyMap())).thenReturn(List.of());
            when(metrics.snapshot(null)).thenReturn(new IdempotentMetricsSnapshot(1, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
            when(metrics.topScopesWithWindow(10, null)).thenReturn(new IdempotentMetricsService.TopScopes(1, 0, 1, List.of()));
            var data = mock(DataSource.class);
            console = new PbacIdempotentConsole(data, transactions, releases, REGISTRY, CLOCK, ZoneOffset.UTC,
                Duration.ofMinutes(5), decisions::add, mutations::add);
            ReflectionTestUtils.setField(console, "fence", sources);
            ReflectionTestUtils.setField(console, "jdbc", jdbc);
            ReflectionTestUtils.setField(console, "named", named);
            metricQueries = new PbacIdempotentMetricsQueries(data, transactions, releases, REGISTRY, metrics, CLOCK,
                ZoneOffset.UTC, Duration.ofMinutes(5), decisions::add);
            ReflectionTestUtils.setField(metricQueries, "grants", sources);
            ReflectionTestUtils.setField(metricQueries, "jdbc", jdbc);
        }

        private void useMetricsRelease(PolicyRelease release) {
            var validated = mock(JdbcPolicyReleaseStore.ValidatedRelease.class, withSettings().mockMaker(MockMakers.INLINE));
            var bundle = release.compile(REGISTRY, Set.of());
            when(validated.release()).thenReturn(release);
            when(validated.bundle()).thenReturn(bundle);
            when(releases.readValidatedActiveForExecution(REGISTRY, Set.of())).thenReturn(validated);
        }

        void asActor(Runnable operation) {
            var auth = UsernamePasswordAuthenticationToken.authenticated("test", "unused", List.of());
            SecurityContextHolder.getContext().setAuthentication(auth);
            TenantContext.clear();
            TenantContext.setActiveScopeType("PLATFORM");
            try (var identity = mockStatic(CurrentSubjectIdentity.class, withSettings().mockMaker(MockMakers.INLINE));
                 var active = mockStatic(ActiveTenantResponseSupport.class, withSettings().mockMaker(MockMakers.INLINE))) {
                identity.when(() -> CurrentSubjectIdentity.resolveUserId(auth)).thenReturn(15L);
                active.when(() -> ActiveTenantResponseSupport.resolveActiveTenantId(auth)).thenReturn(null);
                operation.run();
            } finally {
                SecurityContextHolder.clearContext();
                TenantContext.clear();
            }
        }

        void invoke(String point, long id) {
            var rule = new IdempotentConsoleCommands.Rule("test", "scene", "business", true, 60);
            switch (point) {
                case "idempotent-console.rule.read" -> console.list(IdempotentConsoleCommands.Kind.RULE, 0, 10);
                case "idempotent-console.record.read" -> console.list(IdempotentConsoleCommands.Kind.RECORD, 0, 10);
                case "idempotent-console.blacklist.read" -> console.list(IdempotentConsoleCommands.Kind.BLACKLIST, 0, 10);
                case "idempotent-console.rule.create" -> assertEquals(42, console.createRule(rule));
                case "idempotent-console.rule.update" -> console.updateRule(id, rule);
                case "idempotent-console.rule.delete" -> console.deleteRule(id);
                case "idempotent-console.rule.status" -> console.status(new IdempotentConsoleCommands.Batch(List.of(id)), true);
                case "idempotent-console.record.retry" -> console.retry(new IdempotentConsoleCommands.Retry(Long.toString(id)));
                case "idempotent-console.blacklist.create" -> assertEquals(42, console.createBlacklist(new IdempotentConsoleCommands.Blacklist("key", "test")));
                case "idempotent-console.blacklist.delete" -> console.deleteBlacklist(id);
                case "idempotent-metrics.summary" -> metricQueries.summary(null);
                case "idempotent-metrics.mq" -> metricQueries.mq(null);
                case "idempotent-metrics.top-scopes" -> metricQueries.topScopes(null, 10);
                default -> throw new AssertionError("Unreviewed public entry: " + point);
            }
        }
    }

    private static OperationRegistry configuredRegistry() {
        var operations = new ArrayList<OperationRegistry.Operation>();
        for (var module : MODULES) for (var contract : module.operations())
            operations.add(new OperationRegistry.Operation("customer:idempotent:operation-" + operations.size(),
                contract.resourceType(), contract.executionPoints(), contract.attributeSchema()));
        return new OperationRegistry(operations);
    }
}
