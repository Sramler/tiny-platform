package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PlatformUserBatchDeleteExecutionTest {
    static class Transactions extends AbstractPlatformTransactionManager {
        int commits,rollbacks;
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition def){}
        protected void doCommit(DefaultTransactionStatus status){commits++;}
        protected void doRollback(DefaultTransactionStatus status){rollbacks++;}
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void laterProtectedTargetRollsBackEarlierMutationAndNeverWritesReceipt(){run(true,false,true);}
    @Test void missingLoginTotpDoesNotAddAnUnconfiguredGate(){run(false,true,false);}
    @Test void missingVerificationProviderFailsClosedBeforeDatabaseTransaction(){run(false,false,false,false,false,false);}
    @Test void configuredVerificationRejectsBeforeMutation(){run(false,true,false,false,true);}
    @Test void validBatchAuthorizesEachTargetAndCommitsSingleReceipt(){run(false,false,false);}
    @Test void objectPolicyDenialOnSecondTargetRollsBackWholeBatch(){run(false,false,true,true);}
    private void run(boolean secondBuiltin,boolean missingTotp,boolean twoTargets){run(secondBuiltin,missingTotp,twoTargets,false);}
    private void run(boolean secondBuiltin,boolean missingTotp,boolean twoTargets,boolean policyDeniesSecond){run(secondBuiltin,missingTotp,twoTargets,policyDeniesSecond,false);}
    private void run(boolean secondBuiltin,boolean missingTotp,boolean twoTargets,boolean policyDeniesSecond,boolean verificationRequired){run(secondBuiltin,missingTotp,twoTargets,policyDeniesSecond,verificationRequired,true);}
    private void run(boolean secondBuiltin,boolean missingTotp,boolean twoTargets,boolean policyDeniesSecond,boolean verificationRequired,boolean bindVerification){
        var now=Instant.parse("2026-10-20T00:00:00Z");var tx=new Transactions();
        TenantContext.setActiveScopeType("PLATFORM");
        var user=new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var release=new PolicyRelease(1,List.of(new PolicyModel.Policy("delete",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),"platform-user",PolicyModel.Effect.ALLOW,policyDeniesSecond?new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("9")):new PolicyModel.Constant(true),Set.of())),List.of());
        var policies=mock(JdbcPolicyReleaseStore.class);when(policies.readActiveForExecution()).thenReturn(release);
        var grants=List.of(new PlatformRoleGrantReader.GrantView(1,2,3,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),now.minusSeconds(60),now.plusSeconds(600),4,"{\"kind\":\"constant\",\"value\":true}"));
        var sql=new ArrayList<String>();
        var verification=mock(com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort.class);
        when(verification.verifyOperation(any(),any())).thenAnswer(call->{
            if(verificationRequired)throw new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required(new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),"1",true,Set.of(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Method.PASSWORD),60));
            return call.getArgument(1);
        });
        try(var verificationBinding=bindVerification?com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(verification):null;
            var facts=mockStatic(RecentAuthenticationFacts.class);
            var jdbc=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
                String method=call.getMethod().getName();
                if(method.equals("queryForList")){
                    String query=call.getArgument(0);sql.add(query);
                    if(query.startsWith("SELECT subject_id"))return List.of();
                    if(query.startsWith("SELECT CAST(builtin")){
                        Object id=call.getArguments()[1];
                        return List.of(Map.of("builtin",secondBuiltin && Long.valueOf(10).equals(id)?1:0,"enabled",1));
                    }
                    if(query.startsWith("SELECT user_id,status"))return List.of(Map.of("user_id",9L,"status","ACTIVE","display_name","test","revision",1L));
                    return List.of();
                }
                if(method.equals("update")){sql.add(call.getArgument(0));return 1;}
                if(method.equals("queryForMap"))return Map.of("status","REMOVED","revision",2L);
                return RETURNS_DEFAULTS.answer(call);
            }));
            var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(fence,context)->when(fence.execute(eq(7L),eq(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.profile.delete")).action())),any())).thenAnswer(call->((Function<JdbcPlatformRoleGrantFence.Sources,Object>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(grants,now,now.plusSeconds(600)))))){
            facts.when(()->RecentAuthenticationFacts.evaluate(any(),any(),any(),any())).thenReturn(new RecentAuthenticationFacts.Evidence(missingTotp?RecentAuthenticationFacts.State.UNKNOWN:RecentAuthenticationFacts.State.RECENT,missingTotp?null:now,missingTotp?null:now.plusSeconds(300)));
            var service=new JdbcPlatformUserMutations(mock(DataSource.class),tx,policies,ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-user.profile.create","platform-user.profile.delete","platform-user.profile.status")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),record->{},record->{});
            var targets=twoTargets?List.of(new PlatformUserDeleteTarget(9L,"1"),new PlatformUserDeleteTarget(10L,"1")):List.of(new PlatformUserDeleteTarget(9L,"1"));
            var command=new PlatformUserBatchDeleteCommand(UUID.randomUUID(),targets);
            if(!bindVerification){var rejected=assertThrows(IllegalStateException.class,()->service.batchDelete(command));assertEquals("Trusted operation verification provider required by command adapter",rejected.getMessage());assertEquals(0,tx.commits);assertEquals(0,tx.rollbacks);assertTrue(sql.isEmpty());return;}
            if(verificationRequired){assertThrows(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required.class,()->service.batchDelete(command));assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);}
            else if(policyDeniesSecond){assertThrows(com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected.class,()->service.batchDelete(command));assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);}
            else if(secondBuiltin){assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.batchDelete(command));assertEquals(0,tx.commits);assertEquals(1,tx.rollbacks);}
            else {service.batchDelete(command);assertEquals(1,tx.commits);assertEquals(0,tx.rollbacks);}
            assertEquals(verificationRequired?0:1,sql.stream().filter(q->q.startsWith("UPDATE platform_user_profile")).count());
            assertEquals(secondBuiltin||policyDeniesSecond||verificationRequired?0:1,sql.stream().filter(q->q.startsWith("INSERT INTO pbac_platform_user_delete_receipt")).count());
        }
    }
}
