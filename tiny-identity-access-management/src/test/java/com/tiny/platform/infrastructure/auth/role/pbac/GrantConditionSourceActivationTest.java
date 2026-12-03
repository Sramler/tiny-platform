package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.service.RolePermissionChanges;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GrantConditionSourceActivationTest {
    static final Scope PLATFORM=new Scope(ScopeKind.PLATFORM,"platform");
    static final String ACTION="access:api-endpoint:view", RESOURCE="api-endpoint";
    static final String CONDITION="{\"kind\":\"constant\",\"value\":true}";
    static final Instant NOW=Instant.parse("2026-10-27T00:00:00Z");
    static class Transactions extends AbstractPlatformTransactionManager {
        int commits,rollbacks;
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus status){commits++;}
        protected void doRollback(DefaultTransactionStatus status){rollbacks++;}
    }
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void newGrantActivatesWithoutDuplicatePublishedAllow(){run(false,false);}
    @Test void singleProofInsertFailureRollsBackGrantCommand(){run(false,true);}
    @Test void batchProofInsertFailureRollsBackWholeCommand(){run(true,true);}
    @Test void missingOrRevokedPlatformSourceIsAuthorizationDenialNotInternalFailure(){
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var tx=new Transactions();var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(15,List.of(),List.of()));
        try(var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(mock,context)->when(mock.execute(eq(7L),eq(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.read")).action())),any())).thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source")))){
            var commands=new JdbcGrantConditionCommands(mock(DataSource.class),tx,releases,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),mock(RolePermissionChanges.class),Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},ignored->{});
            assertThrows(AccessDeniedException.class,()->commands.read(9,11));assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);
        }
    }
    @SuppressWarnings("unchecked")
    private void run(boolean batch,boolean failProof){
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var tx=new Transactions();var changes=mock(RolePermissionChanges.class);var releases=mock(JdbcPolicyReleaseStore.class);
        when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(13,List.of(),List.of()));
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var stateReads=new java.util.concurrent.atomic.AtomicInteger();
        var writes=new ArrayList<String>();
        var mutations=new ArrayList<JdbcGrantConditionCommands.Mutation>();
        try(var binding=TrustedRiskFactsPip.bind(mock(TrustedRiskFactsPort.class));
            var jdbc=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
                if(call.getArguments().length==0 || !(call.getArgument(0) instanceof String sql)) return RETURNS_DEFAULTS.answer(call);
                if(call.getMethod().getName().equals("update")){
                    writes.add(sql);
                    return failProof && sql.startsWith("INSERT INTO pbac_source_authorization_receipt")?0:1;
                }
                if(call.getMethod().getName().equals("queryForObject")) return sql.startsWith("SELECT generation")?0L:1L;
                if(call.getMethod().getName().equals("queryForList")){
                    if(sql.startsWith("SELECT id FROM role WHERE id=? AND"))return List.of(Map.of("id",9L));
                    if(sql.startsWith("SELECT permission_code"))return List.of(Map.of("permission_code",ACTION));
                    if(sql.startsWith("SELECT rp.id,c.condition_document"))return stateReads.getAndIncrement()==0?List.of():List.of(Map.of("id",1L,"revision",0L,"condition_document",CONDITION));
                    if(sql.contains("SELECT c.condition_document,c.revision"))return List.of(Map.of("revision",0L,"condition_document",CONDITION,"binding_generation",1L,"condition_generation",1L));
                    return List.of();
                }
                return RETURNS_DEFAULTS.answer(call);
            }));
            var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(mock,context)->
                when(mock.execute(anyLong(),anyString(),any())).thenAnswer(call->((Function<JdbcPlatformRoleGrantFence.Sources,Object>)call.getArgument(2))
                    .apply(new JdbcPlatformRoleGrantFence.Sources(List.of(),NOW,NOW.plusSeconds(60)))));
            var executions=mockConstruction(PbacExecutionService.class)){
            var commands=new JdbcGrantConditionCommands(mock(DataSource.class),tx,releases,registry,changes,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},mutations::add);
            Runnable command=()->{
                if(batch) commands.writeBatch(9,new GrantConditionBatchCommand(UUID.randomUUID(),List.of(new GrantConditionBatchCommand.Addition(20721,"ABSENT",CONDITION)),List.of()));
                else commands.write(9,20721,new GrantConditionCommand(UUID.randomUUID(),"ABSENT",CONDITION));
            };
            if(failProof) assertEquals("Source activation receipt insert failed",assertThrows(IllegalStateException.class,command::run).getMessage());else assertDoesNotThrow(command::run);
            assertEquals(2,executions.constructed().size(),"Both existing governance checkpoints remain");
            assertEquals(failProof?0:1,tx.commits);assertEquals(failProof?1:0,tx.rollbacks);
            verify(changes).change(eq(9L),any());
            assertTrue(writes.stream().anyMatch(sql->sql.startsWith("INSERT INTO role_permission")));
            assertTrue(writes.stream().anyMatch(sql->sql.startsWith("INSERT INTO pbac_source_authorization_receipt")));
            assertEquals(!failProof,writes.stream().anyMatch(sql->sql.startsWith("INSERT INTO pbac_source_authorization(")));
            assertEquals(failProof?0:1,mutations.size());
            // Mock transaction manager proves a whole-command rollback signal, not physical DB rollback.
        }
    }
}
