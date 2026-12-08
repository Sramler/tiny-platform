package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedConstruction;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcExportTaskQueriesTest {
    private static final Instant NOW = Instant.parse("2026-12-07T02:00:00Z");
    private static final String TASK = "sample-task";
    private static final long ACTOR = 7L;
    private static final String POINT = "platform.export.task.list";
    private static final String ACTION = "platform:export:task:list";
    private final List<PbacExecutionService.AuditRecord> audit = new ArrayList<>();
    private final Connection connection = mock(Connection.class);
    private MockedConstruction<JdbcPlatformRoleGrantFence> fences;
    private MockedConstruction<NamedParameterJdbcTemplate> templates;
    private JdbcExportTaskQueries queries;
    private NamedParameterJdbcTemplate jdbc;

    @BeforeEach void setUp() throws Exception {
        var contract = OperationContracts.requireExecutionPoint(POINT);
        var registry = new OperationRegistry(List.of(new OperationRegistry.Operation(ACTION, contract.resourceType(),
                contract.executionPoints(), contract.attributeSchema())));
        var owner = new PolicyModel.Same(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId"),
                new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"));
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
        var policy = new PolicyModel.Policy("owned-tasks", scope, ACTION, contract.resourceType(),
                PolicyModel.Effect.ALLOW, owner, Set.of());
        var releases = mock(JdbcPolicyReleaseStore.class);
        when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(1, List.of(policy), List.of()));
        var until = NOW.plusSeconds(60);
        var grant = new PlatformRoleGrantReader.GrantView(1, 2, 3, ACTION, NOW.minusSeconds(1), until, 4,
                new String(new PolicyReleaseCodec().encodeCondition(new PolicyModel.Constant(true)), StandardCharsets.UTF_8));
        var sources = new JdbcPlatformRoleGrantFence.Sources(List.of(grant), NOW, until);
        fences = mockConstruction(JdbcPlatformRoleGrantFence.class, (fence, construction) ->
                when(fence.execute(eq(ACTOR), eq(ACTION), any())).thenAnswer(invocation ->
                        invocation.<Function<JdbcPlatformRoleGrantFence.Sources, ?>>getArgument(2).apply(sources)));
        templates = mockConstruction(NamedParameterJdbcTemplate.class);
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        queries = new JdbcExportTaskQueries(AuthenticationFreshnessPolicy.defaults(), source,
                new DataSourceTransactionManager(source), releases, registry, Clock.fixed(NOW, ZoneOffset.UTC),
                ZoneOffset.UTC, audit::addAll);
        jdbc = templates.constructed().getFirst();
        when(jdbc.queryForList(startsWith("SELECT t.id FROM"), anyMap(), eq(String.class))).thenReturn(List.of(TASK));
        TenantContext.setActiveScopeType("PLATFORM");
        var principal = new SecurityUser(ACTOR, null, "tester", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    @AfterEach void cleanUp() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
        templates.close();
        fences.close();
    }

    @ParameterizedTest
    @CsvSource({"RUNNING,18432", "PUBLISHED,100001"})
    void visibleTaskReturnsLockedProgressOrNewStatus(String status, long rows) {
        when(jdbc.queryForList(endsWith("ORDER BY t.id FOR SHARE"), anyMap()))
                .thenReturn(List.of(lockedTask(ACTOR, status, rows)));
        var result = queries.list(true).getFirst();
        assertEquals(TASK, result.taskId());
        assertEquals(status, result.status());
        assertEquals(Long.toString(rows), result.processedRows());
        assertEquals(PolicyModel.Outcome.ALLOW, audit.getFirst().decision().outcome());
    }

    @Test void candidateNoLongerMatchingTheLockedVisibilityQueryCannotReturnAStaleView() throws Exception {
        when(jdbc.queryForList(endsWith("ORDER BY t.id FOR SHARE"), anyMap())).thenReturn(List.of());
        var error = assertThrows(BusinessException.class, () -> queries.list(true));
        assertEquals(ErrorCode.RESOURCE_CONFLICT, error.getErrorCode());
        var discovery = org.mockito.ArgumentCaptor.forClass(String.class);
        var locking = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(discovery.capture(), anyMap(), eq(String.class));
        verify(jdbc).queryForList(locking.capture(), anyMap());
        // Match the policy in both WHERE clauses, excluding the projected owner column from the check.
        String discovered = discovery.getValue();
        String predicate = discovered.substring(discovered.indexOf(" AND (") + 5, discovered.indexOf(" ORDER BY"));
        assertTrue(predicate.contains("t.subject_id"));
        assertTrue(locking.getValue().contains("AND " + predicate + " ORDER BY t.id FOR SHARE"));
        verify(connection).rollback();
    }

    @Test void finalObjectPolicyUsesTheLockedOwnerEvenIfSqlReturnsAnUnexpectedRow() throws Exception {
        when(jdbc.queryForList(endsWith("ORDER BY t.id FOR SHARE"), anyMap()))
                .thenReturn(List.of(lockedTask(ACTOR + 1, "RUNNING", 18432)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> queries.list(true));
        assertEquals(PolicyModel.Outcome.NOT_APPLICABLE, audit.getFirst().decision().outcome());
        verify(connection).rollback();
    }

    @Test void revokedPlatformSourceRejectsBeforeDiscoveringOrReturningTasks() throws Exception {
        doThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source"))
                .when(fences.constructed().getFirst()).execute(eq(ACTOR), eq(ACTION), any());
        assertThrows(AccessDeniedException.class, () -> queries.list(true));
        verifyNoInteractions(jdbc);
        verify(connection).rollback();
    }

    private static Map<String, Object> lockedTask(long owner, String status, long rows) {
        return Map.of("id", TASK, "task_id", TASK, "owner_id", owner, "policy_status", status,
                "status", status, "processed_rows", rows);
    }
}
