package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.authorization.contracts.ExportOperationContracts;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.mockito.MockMakers;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Exercises the real execute dispatch and transaction; a rejected current-source fence cannot reach export work. */
class NativeExportRequestDispatchTest {
    static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
    static final OperationRegistry REGISTRY=registry();
    record Case(boolean platform,NativeExportCommands.Mode mode,List<String> datasets){}
    static Stream<Case> cases(){return Stream.of(true,false).flatMap(platform->Stream.of(NativeExportCommands.Mode.SYNC,NativeExportCommands.Mode.ASYNC).flatMap(mode->Stream.of(List.of("user"),List.of("demo_export_usage"),List.of("user","demo_export_usage")).map(datasets->new Case(platform,mode,datasets))));}

    @TestFactory Stream<DynamicTest> currentSourceRequirementsMatchScopeModeAndEveryDataset(){
        return cases().map(c->DynamicTest.dynamicTest((c.platform?"PLATFORM":"TENANT")+"/"+c.mode+"/"+c.datasets,()->{
            var expected=new HashSet<String>();for(String verb:List.of("submit","execute","publish","field"))expected.add(action(c.platform,verb));
            if(c.mode==NativeExportCommands.Mode.SYNC)expected.add(action(c.platform,"download"));
            for(String dataset:c.datasets)expected.add(action(c.platform,dataset.equals("user")?"user-row":"usage-row"));
            var f=new Fixture(c,expected);
            f.asActor(()->{
                // Every required source is independently indispensable; none is inferred
                // from submission or copied from the caller's other scope.
                for(String missing:expected){
                    f.missing=missing;var work=new AtomicBoolean();
                    assertThrows(AccessDeniedException.class,()->f.authority.execute(c.mode,request(c.datasets),context->{work.set(true);return "must not execute";}));
                    assertFalse(work.get());
                }
            });
            assertEquals(expected.size(),f.transactions.rollbacks);assertEquals(0,f.transactions.commits);
            verifyNoInteractions(f.proofs,f.data);
            if(c.platform)verifyNoInteractions(f.tenant);else verifyNoInteractions(f.platform);
        }));
    }
    @Test void absentOriginalIdentityRejectsBeforeOpeningATransactionOrReadingSources(){
        var f=new Fixture(new Case(true,NativeExportCommands.Mode.SYNC,List.of("user")),Set.of());
        VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();
        assertThrows(VerifiedCredentialContext.Rejected.class,()->f.authority.execute(NativeExportCommands.Mode.SYNC,request(List.of("user")),c->{throw new AssertionError("No business callback");}));
        assertEquals(0,f.transactions.begins);verifyNoInteractions(f.platform,f.tenant,f.proofs,f.data);
    }
    static String action(boolean platform,String verb){return REGISTRY.requireExecutionPoint("export.native."+(platform?"platform":"tenant")+"."+verb).action();}
    static NativeExportRequest request(List<String> datasets){var column=new NativeExportRequest.Column("ID","id",List.of(),Map.of());return new NativeExportRequest("test.xlsx",10,datasets.stream().map(dataset->new NativeExportRequest.Sheet(dataset,dataset,Map.of(),List.of(column),null,Map.of())).toList());}
    static final class Transactions extends AbstractPlatformTransactionManager{
        int begins,commits,rollbacks;protected Object doGetTransaction(){return new Object();}protected void doBegin(Object t,TransactionDefinition d){begins++;}protected void doCommit(DefaultTransactionStatus s){commits++;}protected void doRollback(DefaultTransactionStatus s){rollbacks++;}
    }
    static final class Fixture{
        final DataSource data=mock(DataSource.class);
        final Transactions transactions=new Transactions();
        final JdbcPlatformRoleGrantFence platform=mock(JdbcPlatformRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
        final JdbcTenantRoleGrantFence tenant=mock(JdbcTenantRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
        final AuthorizationSourceProofReader proofs=mock(AuthorizationSourceProofReader.class);
        final NativeExportRequestAuthority authority;
        final Case scenario;String missing;
        Fixture(Case scenario,Set<String> expected){
            this.scenario=scenario;var releases=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(MockMakers.INLINE));
            when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(1,List.of(),List.of()));
            when(platform.executeActions(eq(15L),anySet(),any())).thenAnswer(i->{Set<String> actual=i.getArgument(1);assertEquals(expected,actual);assertTrue(actual.contains(missing));throw new JdbcPlatformRoleGrantFence.SourceRejected("Missing requested current source");});
            when(tenant.executeActions(eq(15L),eq(1L),anySet(),any())).thenAnswer(i->{Set<String> actual=i.getArgument(2);assertEquals(expected,actual);assertTrue(actual.contains(missing));throw new JdbcTenantRoleGrantFence.SourceRejected("Missing requested current source");});
            authority=new NativeExportRequestAuthority(data,transactions,releases,REGISTRY,new NativeExportDocuments(new tools.jackson.databind.ObjectMapper()),Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,records->{throw new AssertionError("Source rejection must not fabricate a PDP event");});
            ReflectionTestUtils.setField(authority,"platform",platform);ReflectionTestUtils.setField(authority,"tenant",tenant);ReflectionTestUtils.setField(authority,"proofs",proofs);
        }
        void asActor(Runnable run){
            String scope=scenario.platform?"PLATFORM":"TENANT";Long owner=scenario.platform?null:1L;
            var factor=new CredentialRealmProof(15,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",NOW.minusSeconds(10),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,owner,owner,"1",Instant.EPOCH));
            var original=new VerifiedCredentialContext.Snapshot(15,owner,scope,owner,"a".repeat(64),Instant.EPOCH,NOW.plusSeconds(300),NOW.plusSeconds(300),List.of(factor),VerifiedCredentialContext.Kind.REQUEST);
            var auth=UsernamePasswordAuthenticationToken.authenticated("actor","unused",List.of());SecurityContextHolder.getContext().setAuthentication(auth);
            try(var verified=VerifiedCredentialContext.bind(original);var identity=mockStatic(CurrentSubjectIdentity.class,withSettings().mockMaker(MockMakers.INLINE));var context=mockStatic(TenantContext.class,withSettings().mockMaker(MockMakers.INLINE))){
                identity.when(()->CurrentSubjectIdentity.resolveUserId(auth)).thenReturn(15L);context.when(TenantContext::getActiveScopeType).thenReturn(scope);context.when(TenantContext::getActiveTenantId).thenReturn(owner);context.when(TenantContext::getActiveScopeId).thenReturn(owner);run.run();
            }finally{SecurityContextHolder.clearContext();}
        }
    }
    static OperationRegistry registry(){var operations=new ArrayList<OperationRegistry.Operation>();for(var module:new ExportOperationContracts().modules())for(var contract:module.operations())operations.add(new OperationRegistry.Operation("customer:export:operation-"+operations.size(),contract.resourceType(),contract.executionPoints(),contract.attributeSchema()));return new OperationRegistry(operations);}
}
