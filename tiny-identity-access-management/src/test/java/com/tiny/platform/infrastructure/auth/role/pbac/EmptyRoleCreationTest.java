package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public creation/update commands with the real final PDP, trusted source fixtures and no real DB. */
class EmptyRoleCreationTest {
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    @ParameterizedTest @ValueSource(booleans={false,true})
    void createOnlyPersistsDefinitionAndAuditWithoutReadingOrGrantingNavigation(boolean platform) throws Exception {
        run(platform,false,false);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void deniedCreateNeverInsertsOrGrantsAnything(boolean platform) throws Exception {
        run(platform,true,false);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void updateDoesNotRewriteExistingNavigationOrOtherBindings(boolean platform) throws Exception {
        run(platform,false,true);
    }
    @SuppressWarnings("unchecked")
    private void run(boolean platformScope,boolean deny,boolean update) throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        var platform=mock(JdbcPlatformRoleGrantFence.class); var tenant=mock(JdbcTenantRoleGrantFence.class);
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var action=registry.requireExecutionPoint(update?"role.update":"role.create").action();
        var scope=new Scope(platformScope?ScopeKind.PLATFORM:ScopeKind.TENANT,platformScope?"platform":"7");
        var release=new PolicyRelease(17,List.of(new Policy("fixture",scope,action,"managed-role",
            deny?Effect.DENY:Effect.ALLOW,new Constant(true),Set.of())),List.of());
        var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(release);
        String condition="{\"kind\":\"constant\",\"value\":true}";
        var pg=new PlatformRoleGrantReader.GrantView(1,2,3,action,NOW.minusSeconds(1),NOW.plusSeconds(600),4,condition);
        var tg=new TenantRoleGrantReader.GrantView(1,7,5,1,2,3,action,NOW.minusSeconds(1),NOW.plusSeconds(600),4,condition);
        doAnswer(i->i.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(
            new JdbcPlatformRoleGrantFence.Sources(List.of(pg),NOW,NOW.plusSeconds(600)))).when(platform).execute(anyLong(),anyString(),any());
        doAnswer(i->i.<Function<JdbcTenantRoleGrantFence.Sources,Object>>getArgument(3).apply(
            new JdbcTenantRoleGrantFence.Sources(List.of(tg),NOW,NOW.plusSeconds(600)))).when(tenant).execute(anyLong(),anyLong(),anyString(),any());
        var tx=mock(TransactionTemplate.class);
        doAnswer(i->i.<TransactionCallback<Object>>getArgument(0).doInTransaction(mock(TransactionStatus.class))).when(tx).execute(any());
        var row=Map.<String,Object>of("id",101L,"code","ROLE_EMPTY_TEST","name","Empty fixture","enabled",1,
            "builtin",0,"risk_level","NORMAL","approval_mode","NONE");
        when(jdbc.queryForMap(anyString(),eq(101L))).thenReturn(row);
        if(update)when(jdbc.queryForList(startsWith(JdbcRoleDefinitions.COLUMNS),any(Object[].class))).thenReturn(List.of(row));
        var connection=mock(Connection.class);var statement=mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString(),eq(Statement.RETURN_GENERATED_KEYS))).thenReturn(statement);
        doAnswer(i->{i.<PreparedStatementCreator>getArgument(0).createPreparedStatement(connection);
            i.<KeyHolder>getArgument(1).getKeyList().add(Map.of("id",101L));return 1;
        }).when(jdbc).update(any(PreparedStatementCreator.class),any(KeyHolder.class));
        var mutations=new ArrayList<JdbcRoleDefinitions.Mutation>(); var audits=new ArrayList<PbacExecutionService.AuditRecord>();
        var target=mock(JdbcRoleDefinitions.class,CALLS_REAL_METHODS);
        for(var entry:Map.<String,Object>of("jdbc",jdbc,"platform",platform,"tenant",tenant,"registry",registry,
            "releases",releases,"transaction",tx,"clock",Clock.fixed(NOW,ZoneOffset.UTC),"zone",ZoneOffset.UTC,
            "recentAge",Duration.ofMinutes(5)).entrySet())ReflectionTestUtils.setField(target,entry.getKey(),entry.getValue());
        ReflectionTestUtils.setField(target,"audit",(Consumer<PbacExecutionService.AuditRecord>)audits::add);
        ReflectionTestUtils.setField(target,"mutations",(Consumer<JdbcRoleDefinitions.Mutation>)mutations::add);
        try(var actors=mockStatic(CurrentActorResolver.class);var context=mockStatic(TenantContext.class)) {
            actors.when(()->CurrentActorResolver.resolveUserId(any())).thenReturn(1L);
            actors.when(()->CurrentActorResolver.resolveActiveTenantId(any())).thenReturn(platformScope?null:7L);
            context.when(TenantContext::getActiveTenantId).thenReturn(platformScope?null:7L);
            context.when(TenantContext::getActiveScopeId).thenReturn(platformScope?null:7L);
            context.when(TenantContext::getActiveScopeType).thenReturn(platformScope?"PLATFORM":"TENANT");
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("fixture",null,List.of()));
            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var dto=new RoleCreateUpdateDto();dto.setCode("ROLE_EMPTY_TEST");dto.setName("Empty fixture");dto.setEnabled(true);
            if(deny) {
                assertThrows(PbacExecutionService.AuthorizationRejected.class,()->target.create(dto));
                verify(jdbc,never()).update(any(PreparedStatementCreator.class),any(KeyHolder.class));
                assertTrue(mutations.isEmpty());
            } else {
                if(update)target.update(101L,dto);else assertEquals(101L,target.create(dto));
                assertEquals(1,mutations.size());assertEquals(platformScope?null:7L,mutations.getFirst().tenantId());
                assertFalse(mutations.getFirst().after().containsKey("initialNavigationKeys"));
                if(!update)verify(connection).prepareStatement(startsWith("INSERT INTO role "),eq(Statement.RETURN_GENERATED_KEYS));
            }
            assertFalse(audits.isEmpty());
            for(var invocation:mockingDetails(jdbc).getInvocations()) {
                if(invocation.getRawArguments().length>0 && invocation.getRawArguments()[0] instanceof String sql) {
                    assertFalse(sql.contains("role_navigation")||sql.contains("role_permission")||sql.contains("role_assignment"));
                    assertFalse(sql.matches("(?is).*\\bFROM menu\\b.*"));
                }
            }
        } finally {TransactionSynchronizationManager.clear();SecurityContextHolder.clearContext();}
    }
}
