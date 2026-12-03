package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulingQueryPolicyDeadlineTest {
    private static final Instant NOW=Instant.parse("2026-10-30T00:00:00Z"),UNTIL=NOW.plusSeconds(600);
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    record Query(Class<?> type,String action,String resource,String verb,Attribute totp) {}
    @Test void allSixQueryContextsOnlyBindRecentFactorDeadlineWhenTheirPolicyReferencesIt() throws Exception {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var queries=List.of(
            new Query(JdbcSchedulingTaskQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("list"))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task"),"list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))),
            new Query(JdbcSchedulingTaskTypeQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("list"))){case "false|list" -> Set.of("tenant.scheduling.task-type.list"); case "false|read" -> Set.of("tenant.scheduling.task-type.read"); case "false|delete" -> Set.of("tenant.scheduling.task-type.delete"); case "false|update" -> Set.of("tenant.scheduling.task-type.update"); case "false|create" -> Set.of("tenant.scheduling.task-type.create"); case "true|list" -> Set.of("platform.scheduling.task-type.list"); case "true|read" -> Set.of("platform.scheduling.task-type.read"); case "true|delete" -> Set.of("platform.scheduling.task-type.delete"); case "true|update" -> Set.of("platform.scheduling.task-type.update"); case "true|create" -> Set.of("platform.scheduling.task-type.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task-type"),"list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))),
            new Query(JdbcSchedulingChainQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("list"))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain"),"list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))),
            new Query(JdbcSchedulingChainVersionQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("list"))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain-version"),"list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))),
            new Query(JdbcSchedulingAuditQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("list"))){case "false|list" -> Set.of("tenant.scheduling.audit.list"); case "false|read" -> Set.of("tenant.scheduling.audit.read"); case "true|list" -> Set.of("platform.scheduling.audit.list"); case "true|read" -> Set.of("platform.scheduling.audit.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-audit"),"list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))),
            new Query(JdbcSchedulingRuntimeQueries.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf(("run:list"))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-runtime"),"run:list",(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))));
        var proof=new CredentialRealmProof(1481,17,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_TOTP",NOW.minusSeconds(299),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
        var user=new SecurityUser(1481L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof))));
        try {
            for(var query:queries) for(boolean required:List.of(false,true)) {
                var clock=new MutableClock();
                var instance=query.type().getConstructor(AuthenticationFreshnessPolicy.class,DataSource.class,PlatformTransactionManager.class,JdbcPolicyReleaseStore.class,OperationRegistry.class,Clock.class,ZoneId.class,Consumer.class)
                    .newInstance(AuthenticationFreshnessPolicy.defaults(),mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,clock,ZoneOffset.UTC,(Consumer<List<PbacExecutionService.AuditRecord>>)ignored->{});
                Condition condition=required?new Equal(query.totp(),new Text("RECENT")):new Constant(true);
                var grant=new Grant("g","s","1481",SCOPE,query.action(),query.resource(),condition,NOW.minusSeconds(1),UNTIL,new SourceAuthorization("activation",SCOPE,query.action(),query.resource(),List.of()));
                var method=query.type().getDeclaredMethod("context",long.class,Long.class,boolean.class,Scope.class,String.class,PolicyRelease.class,List.class,Instant.class);method.setAccessible(true);
                TransactionSynchronizationManager.initSynchronization();
                try {
                    var context=method.invoke(instance,1481L,null,true,SCOPE,query.verb(),new PolicyRelease(1,List.of(),List.of()),List.of(grant),UNTIL);
                    var expires=context.getClass().getDeclaredMethod("expires");expires.setAccessible(true);
                    assertEquals(required?NOW.plusSeconds(1):UNTIL,expires.invoke(context),query.type().getSimpleName());
                    clock.now=NOW.plusSeconds(1);
                    for(var synchronization:TransactionSynchronizationManager.getSynchronizations()) {
                        if(required)assertThrows(org.springframework.security.access.AccessDeniedException.class,()->synchronization.beforeCommit(false));
                        else assertDoesNotThrow(()->synchronization.beforeCommit(false));
                    }
                } finally {TransactionSynchronizationManager.clearSynchronization();}
            }
        } finally {SecurityContextHolder.clearContext();}
    }
    private static final class MutableClock extends Clock {
        private Instant now=NOW;
        public ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(ZoneId zone){return this;} public Instant instant(){return now;}
    }
}
