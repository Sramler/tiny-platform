package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public executor, real final PEP and owning transaction; SQL/source transports are controlled. */
class PlatformApprovalQueryLockScopeTest {
    @Test void listUsesCurrentActorFenceWithoutLockingWholePlatformCatalogues() throws Exception{
        var f=new Fixture();f.run(()->assertEquals("result",f.executor.query(new PbacExecutionService.Invocation("role-approval.list","platform"),context->"result")));
        verify(f.sources).execute(eq(7L),eq(f.registry.requireExecutionPoint("role-approval.list").action()),any(),any());
        assertTrue(f.sql.stream().noneMatch(sql->sql.contains("LIMIT 10001")||sql.contains("FROM `role`")||sql.contains("FROM role_permission")||sql.contains("FROM permission")||sql.contains("FROM role_hierarchy")));
        assertEquals("QUERY_FILTER_REQUIRED",f.audit.getFirst().decision().reason());
    }
    @Test void listOnlyAuthorityDoesNotRequireOptionalApprovalProjectionActions() throws Exception{
        var f=new Fixture();for(String point:List.of("role-approval.approve","role-approval.reject","role-approval.cancel","role-delegation.grant","role-delegation.revoke"))f.missing.add(f.registry.requireExecutionPoint(point).action());
        f.run(()->assertEquals(Set.of(),f.executor.query(new PbacExecutionService.Invocation("role-approval.list","platform"),context->f.executor.projectActions(context,List.of(11L)).get(11L))));
        verify(f.sources,times(1)).execute(eq(7L),eq(f.registry.requireExecutionPoint("role-approval.list").action()),any(),any());
        assertTrue(f.sql.stream().anyMatch(sql -> sql.startsWith("SELECT STRAIGHT_JOIN req.*")
            && sql.contains("req FORCE INDEX (PRIMARY)") && sql.contains("req.id IN (?)")
            && sql.endsWith("FOR SHARE NOWAIT")));
    }
    @Test void revokedSourceCannotReachQueryOrTargetMutation() throws Exception{
        var f=new Fixture();when(f.sources.execute(anyLong(),anyString(),any(),any())).thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("revoked"));
        f.run(()->assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.executor.query(new PbacExecutionService.Invocation("role-approval.list","platform"),context->fail("query executed"))));
        assertEquals("CURRENT_AUTHORIZATION_UNAVAILABLE", f.audit.getLast().decision().reason());
        assertTrue(f.sql.isEmpty());verifyNoInteractions(f.mutations);
    }
    @Test void selectedPageCannotBeReturnedAfterItsSourceExpires() throws Exception {
        var time = new java.util.concurrent.atomic.AtomicReference<>(Fixture.NOW);
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> time.get());
        var f = new Fixture(clock);
        f.run(() -> assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> f.executor.query(
            new PbacExecutionService.Invocation("role-approval.list", "platform"), context -> {
                time.set(Fixture.NOW.plusSeconds(60));
                return "selected page";
            })));
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", f.audit.getLast().decision().reason());
        verifyNoInteractions(f.mutations);
    }
    @Test void sourceFenceUsesAuditedRejectionAtCommit() throws Exception {
        var f = new Fixture();
        when(f.sources.execute(anyLong(), anyString(), any(), any())).thenAnswer(call -> {
            var rejection = call.<Function<JdbcPlatformRoleGrantFence.SourceRejected, RuntimeException>>getArgument(3);
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        throw rejection.apply(new JdbcPlatformRoleGrantFence.SourceRejected("expired"));
                    }
                });
            return call.<Function<JdbcPlatformRoleGrantFence.Sources, Object>>getArgument(2)
                .apply(new JdbcPlatformRoleGrantFence.Sources(List.of(), Fixture.NOW, Fixture.NOW.plusSeconds(60)));
        });
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> f.run(() -> f.executor.query(
            new PbacExecutionService.Invocation("role-approval.list", "platform"), context -> "selected page")));
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", f.audit.getLast().decision().reason());
    }
    @ParameterizedTest @ValueSource(strings={"GRANT","REVOKE"})
    void approvalStillRequiresItsExactIndependentDelegationDecision(String action) throws Exception{
        var f=new Fixture();f.assignmentAction=action;f.missing.add(f.registry.requireExecutionPoint("role-delegation."+action.toLowerCase(Locale.ROOT)).action());
        f.run(()->assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.executor.execute(new PbacExecutionService.Invocation("role-approval.approve","11"),()->fail("mutation executed"))));
        assertEquals(2,f.audit.size());assertEquals("role-approval.approve",f.audit.getFirst().invocation().executionPoint());
        assertEquals("role-delegation."+action.toLowerCase(Locale.ROOT),f.audit.getLast().invocation().executionPoint());assertNotEquals(PolicyModel.Outcome.ALLOW,f.audit.getLast().decision().outcome());verifyNoInteractions(f.mutations);
    }
    @Test void revokeApprovalPreservesIndependentDecisionAndDoesNotReadGrantEffects() throws Exception{
        var f=new Fixture();f.assignmentAction="REVOKE";
        f.run(()->assertEquals("revoked",f.executor.execute(new PbacExecutionService.Invocation("role-approval.approve","11"),()->"revoked")));
        assertEquals(List.of("role-approval.approve","role-delegation.revoke"),f.audit.stream().map(a->a.invocation().executionPoint()).toList());
        assertTrue(f.sql.stream().noneMatch(sql->sql.contains("FROM role_hierarchy")||sql.contains("FROM role_permission")||sql.contains("LIMIT 10001")));
        verify(f.mutations).execute(any(),eq(17L),eq(9L),eq(42L),eq(11L),eq("REVOKE"),any());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void approvalCannotBeProjectedOrExecutedByRequesterOrBeneficiary(boolean requester) throws Exception {
        var f = new Fixture();
        if (requester) f.requestedBy = 7L;
        else f.targetUserId = 7L;
        f.run(() -> {
            var actions = f.executor.query(new PbacExecutionService.Invocation("role-approval.list", "platform"),
                context -> f.executor.projectActions(context, List.of(11L)).get(11L));
            assertFalse(actions.contains("approve"));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> f.executor.execute(new PbacExecutionService.Invocation("role-approval.approve", "11"),
                    () -> fail("mutation executed")));
        });
        verifyNoInteractions(f.mutations);
    }
    static final class Fixture{
        static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
        final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final JdbcPlatformRoleGrantFence sources=mock(JdbcPlatformRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
        final PlatformRoleApprovalMutationAudit mutations=mock(PlatformRoleApprovalMutationAudit.class,withSettings().mockMaker(MockMakers.INLINE));
        final List<PbacExecutionService.AuditRecord> audit=new ArrayList<>();final List<String> sql=new ArrayList<>();final Set<String> missing=new HashSet<>();
        final JdbcPlatformRoleApprovalExecutor executor;final TransactionTemplate tx;String assignmentAction="GRANT";
        long requestedBy = 8L;
        long targetUserId = 9L;
        Fixture() throws Exception { this(Clock.fixed(NOW, ZoneOffset.UTC)); }
        @SuppressWarnings("unchecked") Fixture(Clock clock) throws Exception{
            var source=mock(DataSource.class);var connection=mock(Connection.class);when(source.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_REPEATABLE_READ);
            tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var policies=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(MockMakers.INLINE));when(policies.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(),List.of()));
            var grants=mock(PlatformRoleGrantReader.class);when(grants.read(eq(7L),anyString(),eq(NOW))).thenAnswer(call->{String action=call.getArgument(1);if(missing.contains(action))return List.of();var codec=new PolicyReleaseCodec();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");return List.of(new PlatformRoleGrantReader.GrantView(1,2,3,action,NOW.minusSeconds(1),NOW.plusSeconds(60),4,new String(codec.encodeCondition(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text("7"))),StandardCharsets.UTF_8),new String(codec.encodeSourceAuthorization(new PolicyModel.SourceAuthorization("source",scope,action,registry.requireAction(action).resourceType(),List.of())),StandardCharsets.UTF_8)));});
            executor=new JdbcPlatformRoleApprovalExecutor(source,policies,registry,grants,clock,ZoneOffset.UTC,Duration.ofMinutes(5),audit::add,mutations);
            ReflectionTestUtils.setField(executor,"jdbc",jdbc);ReflectionTestUtils.setField(executor,"sources",sources);
            when(sources.execute(eq(7L),anyString(),any())).thenAnswer(call->call.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(),NOW,NOW.plusSeconds(60))));
            when(sources.execute(eq(7L),anyString(),any(),any())).thenAnswer(call->call.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(),NOW,NOW.plusSeconds(60))));
            when(mutations.execute(any(),anyLong(),anyLong(),anyLong(),nullable(Long.class),anyString(),any())).thenAnswer(call->call.<Supplier<Object>>getArgument(6).get());
            when(jdbc.queryForList(anyString(),eq(Long.class),any(Object[].class))).thenAnswer(call->{sql.add(call.getArgument(0));return List.of(9L);});
            when(jdbc.queryForList(anyString(),eq(String.class),any(Object[].class))).thenAnswer(call->{String query=call.getArgument(0);sql.add(query);return query.contains("platform_user_profile")?List.of("ACTIVE"):List.of();});
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{String query=call.getArgument(0);sql.add(query);return List.of(query.contains("req.*")?approval():Map.of("enabled",1L,"account_non_expired",1L,"account_non_locked",1L,"credentials_non_expired",1L));});
            when(jdbc.queryForMap(anyString(),any(Object[].class))).thenAnswer(call->{String query=call.getArgument(0);sql.add(query);if(query.contains("platform_role_assignment_request"))return approval();var role=new HashMap<String,Object>();role.put("enabled",1L);role.put("role_level","PLATFORM");role.put("tenant_id",null);return role;});
        }
        Map<String,Object> approval(){return Map.of("id",11L,"role_id",42L,"target_user_id",targetUserId,"requested_by",requestedBy,"status","PENDING","action_type",assignmentAction,"role_enabled",1L,"target_enabled",1L);}
        void run(Runnable test){TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));try{tx.executeWithoutResult(status->test.run());}finally{TenantContext.clear();SecurityContextHolder.clearContext();}}
    }
}
