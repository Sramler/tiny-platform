package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog;
import com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionInvalidator;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoleNavigationCompositionTest {
    static class Transactions extends AbstractPlatformTransactionManager {
        int commits, rollbacks;
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus status){commits++;}
        protected void doRollback(DefaultTransactionStatus status){rollbacks++;}
    }
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void standaloneGrantAndRevokeReadBackWithoutNavigationSelection() {
        TenantContext.setActiveScopeType("PLATFORM");
        var user = new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var tx = new Transactions();
        var roles = mock(RoleQueries.class);
        when(roles.detail(9)).thenReturn(Optional.of(new RoleResponseDto()));
        var permissions = mock(RolePermissionQueries.class);
        var conditions = mock(GrantConditionCommands.class);
        var granted = new java.util.concurrent.atomic.AtomicBoolean();
        when(permissions.visiblePermissionIds(9)).thenAnswer(call -> granted.get() ? List.of(5L) : List.of());
        var catalog = new RoleNavigationCatalog(List.of());
        var stored = new JdbcRoleNavigationStore.Snapshot("1",catalog.revision(),List.of(),Set.of());
        try(var jdbc = mockConstruction(JdbcTemplate.class,(template,context) ->
                    when(template.queryForList(contains("standalone_role_action"),eq(Long.class),isNull())).thenReturn(List.of(5L)));
            var stores = mockConstruction(JdbcRoleNavigationStore.class,(store,context) -> {
                when(store.snapshot(9,"PLATFORM",null)).thenReturn(stored);
                when(store.applyDelta(eq(9L),eq("PLATFORM"),isNull(),anyString(),anyString(),eq(Set.of()),eq(Set.of()),eq(7L),any(UUID.class),anyString(),any())).thenReturn(stored);
            })) {
            var service = new RoleNavigationGrants(mock(DataSource.class),tx,roles,permissions,mock(RolePermissionChanges.class),conditions,
                mock(MenuConfigVersionInvalidator.class),mock(AuthorizationAuditService.class),new ObjectMapper());
            when(conditions.writeBatchInTransaction(eq(9L),any())).thenAnswer(call -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                GrantConditionBatchCommand command = call.getArgument(1);
                granted.set(!command.additions().isEmpty());
                return new GrantConditionCommands.BatchResult(List.of(),List.of());
            });
            var before = service.read(9);
            assertEquals(List.of("5"),before.standalonePermissionIds());
            var addition = new GrantConditionBatchCommand.Addition(5L,"ABSENT","{\"kind\":\"constant\",\"value\":true}");
            var saved = service.change(9,new RoleNavigationGrants.Command(UUID.randomUUID(),"1",catalog.revision(),
                Set.of(),Set.of(),List.of(addition),List.of(),Set.of(5L),before.businessRevision()));
            assertEquals(List.of("5"),saved.businessPermissionIds());
            assertTrue(saved.selectedKeys().isEmpty());
            assertEquals(List.of("5"),service.read(9).businessPermissionIds());
            var revoked = service.change(9,new RoleNavigationGrants.Command(UUID.randomUUID(),"1",catalog.revision(),
                Set.of(),Set.of(),List.of(),List.of(5L),Set.of(),saved.businessRevision()));
            assertTrue(revoked.businessPermissionIds().isEmpty());
            assertTrue(service.read(9).businessPermissionIds().isEmpty());
        }
    }
    @Test void businessWriteJoinsNavigationTransactionAndFailureRollsBack() {
        run(true,5L);
    }
    @Test void unrelatedBusinessGrantIsRejectedBeforeAnyWrite() {
        run(false,6L);
    }
    @Test void explicitBusinessDeltaRejectsOverlapDuplicatesAndInvalidIdentifiers() {
        var id=UUID.randomUUID();var revision="a".repeat(64);
        assertThrows(IllegalArgumentException.class,()->new RoleNavigationGrants.Command(id,"1",revision,Set.of(),Set.of(),List.of(),List.of(5L,5L)));
        assertThrows(IllegalArgumentException.class,()->new RoleNavigationGrants.Command(id,"1",revision,Set.of(),Set.of(),List.of(),List.of(0L)));
        var addition=new GrantConditionBatchCommand.Addition(5L,"ABSENT","{\"kind\":\"constant\",\"value\":true}");
        assertThrows(IllegalArgumentException.class,()->new RoleNavigationGrants.Command(id,"1",revision,Set.of(),Set.of(),List.of(addition),List.of(5L)));
        assertTrue(new RoleNavigationGrants.Command(id,"1",revision,Set.of(),Set.of()).removeBusinessPermissionIds().isEmpty());
    }
    @Test void explicitBusinessRevokeAndEntryRemovalCommitTogether() { revoke(false); }
    @Test void stalePresentationRollsBackExplicitBusinessRevoke() { revoke(true); }
    private void revoke(boolean stale) {
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var tx=new Transactions();var conditions=mock(GrantConditionCommands.class);var roles=mock(RoleQueries.class);
        when(roles.detail(9)).thenReturn(Optional.of(new RoleResponseDto()));
        var permissions=mock(RolePermissionQueries.class);when(permissions.visiblePermissionIds(9)).thenReturn(List.of(6L));
        var parent=new RoleNavigationCatalog.Node("MENU:1",null,"页面","MENU","/page","",true,List.of(new RoleNavigationCatalog.Requirement(0,6,false)));
        var edit=new RoleNavigationCatalog.Node("UI_ACTION:2","MENU:1","编辑","UI_ACTION","/page","edit",true,List.of(new RoleNavigationCatalog.Requirement(0,5,false)));
        var view=new RoleNavigationCatalog.Node("UI_ACTION:3","MENU:1","查看","UI_ACTION","/page","view",true,List.of(new RoleNavigationCatalog.Requirement(0,6,false)));
        var catalog=new RoleNavigationCatalog(List.of(parent,edit,view));
        var before=new JdbcRoleNavigationStore.Snapshot("1",catalog.revision(),catalog.nodes(),Set.of("MENU:1","UI_ACTION:2","UI_ACTION:3"));
        var after=new JdbcRoleNavigationStore.Snapshot("2",catalog.revision(),catalog.nodes(),Set.of("MENU:1","UI_ACTION:3"));
        try(var jdbc=mockConstruction(JdbcTemplate.class);var stores=mockConstruction(JdbcRoleNavigationStore.class,(store,context)->{
            when(store.snapshot(9,"PLATFORM",null)).thenReturn(before);
            when(store.applyDelta(eq(9L),eq("PLATFORM"),isNull(),anyString(),anyString(),anySet(),anySet(),eq(7L),any(UUID.class),anyString(),any()))
                .thenAnswer(call->{if(stale)throw new ConcurrentModificationException("stale navigation");return after;});
        })) {
            var service=new RoleNavigationGrants(mock(DataSource.class),tx,roles,permissions,mock(RolePermissionChanges.class),conditions,
                mock(MenuConfigVersionInvalidator.class),mock(AuthorizationAuditService.class),new ObjectMapper());
            doAnswer(call->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());return new GrantConditionCommands.BatchResult(List.of(),List.of("5"));})
                .when(conditions).writeBatchInTransaction(eq(9L),any());
            var businessRevision = service.read(9).businessRevision();
            tx.commits = 0;
            var command=new RoleNavigationGrants.Command(UUID.randomUUID(),"1",catalog.revision(),Set.of(),Set.of("UI_ACTION:2"),List.of(),List.of(5L),Set.of(),businessRevision);
            if(stale)assertThrows(ConcurrentModificationException.class,()->service.change(9,command));
            else assertEquals(Set.of("MENU:1","UI_ACTION:3"),service.change(9,command).selectedKeys());
            verify(conditions).writeBatchInTransaction(eq(9L),argThat(batch->batch.additions().isEmpty()&&batch.removePermissionIds().equals(List.of(5L))));
            assertEquals(stale?0:1,tx.commits);assertEquals(stale?1:0,tx.rollbacks);
        }
    }
    @Test void forgedBroaderFixedPrerequisiteIsRejectedBeforeAnyBusinessWrite() { run(false,5L,true); }
    private void run(boolean failNavigation,long permission) { run(failNavigation,permission,false); }
    private void run(boolean failNavigation,long permission,boolean fixed) {
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var tx=new Transactions();var conditions=mock(GrantConditionCommands.class);var roles=mock(RoleQueries.class);
        when(roles.detail(9)).thenReturn(Optional.of(new RoleResponseDto()));
        var permissions=mock(RolePermissionQueries.class);when(permissions.visiblePermissionIds(9)).thenReturn(List.of(5L));
        var node=new RoleNavigationCatalog.Node("MENU:1",null,"查看","MENU","/page","",true,List.of(new RoleNavigationCatalog.Requirement(0,5,false,fixed?"{\"kind\":\"equal\",\"attribute\":{\"namespace\":\"RESOURCE\",\"name\":\"id\"},\"expected\":{\"kind\":\"text\",\"value\":\"dataset\"}}":null)));
        var catalog=new RoleNavigationCatalog(List.of(node));
        var before=new JdbcRoleNavigationStore.Snapshot("1",catalog.revision(),catalog.nodes(),Set.of());
        try(var jdbc=mockConstruction(JdbcTemplate.class);var stores=mockConstruction(JdbcRoleNavigationStore.class,(store,context)->{
            when(store.snapshot(9,"PLATFORM",null)).thenReturn(before);
            when(store.applyDelta(eq(9L),eq("PLATFORM"),isNull(),anyString(),anyString(),anySet(),anySet(),eq(7L),any(UUID.class),anyString(),any()))
                .thenThrow(new ConcurrentModificationException("stale navigation"));
        })) {
            var service=new RoleNavigationGrants(mock(DataSource.class),tx,roles,permissions,mock(RolePermissionChanges.class),conditions,
                mock(MenuConfigVersionInvalidator.class),mock(AuthorizationAuditService.class),new ObjectMapper());
            doAnswer(call->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ,TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());return new GrantConditionCommands.BatchResult(List.of(),List.of());})
                .when(conditions).writeBatchInTransaction(eq(9L),any());
            var businessRevision = service.read(9).businessRevision();
            tx.commits = 0;
            var command=new RoleNavigationGrants.Command(UUID.randomUUID(),"1",catalog.revision(),Set.of("MENU:1"),Set.of(),
                List.of(new GrantConditionBatchCommand.Addition(permission,"ABSENT",fixed?"{\"kind\":\"constant\",\"value\":true}":"{\"kind\":\"constant\",\"value\":false}")),List.of(),Set.of(),businessRevision);
            if(failNavigation) assertThrows(ConcurrentModificationException.class,()->service.change(9,command));
            else assertThrows(IllegalArgumentException.class,()->service.change(9,command));
            if(failNavigation) verify(conditions).writeBatchInTransaction(eq(9L),any());else verifyNoInteractions(conditions);
            assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);
        }
    }
}
