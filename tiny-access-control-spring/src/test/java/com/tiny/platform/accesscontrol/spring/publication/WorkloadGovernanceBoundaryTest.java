package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.adapter.web.api.WorkloadSourceUseCase;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkloadGovernanceBoundaryTest {
    @Test void missingOriginalAuthenticationRejectsAllWritesBeforeDatabaseAccess(){
        var ds=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var service=new JdbcWorkloadSourceGovernanceService(ds,manager,mock(OperationRegistry.class),mock(JdbcPolicyReleaseStore.class),
            mock(OriginalAuthenticationProof.class),mock(AuthorizationSourceProofReader.class),mock(TrustedRiskFactsPort.class),
            new ObjectMapper(),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(30),mock(RegisteredWorkloadCredentialVerifier.class),audit->{});
        try(var original=mockStatic(VerifiedCredentialContext.class)){
            original.when(VerifiedCredentialContext::current).thenReturn(null);
            assertThrows(AccessDeniedException.class,()->service.propose(new WorkloadSourceUseCase.Propose("worker",0,Instant.now(),Instant.now().plusSeconds(60),List.of())));
            assertThrows(AccessDeniedException.class,()->service.approve("not-an-id",new WorkloadSourceUseCase.Approve("x",0)));
            assertThrows(AccessDeniedException.class,()->service.revoke(new WorkloadSourceUseCase.Revoke("not-an-id",1,1,"test")));
            verifyNoInteractions(ds);
        }
    }

    @Test void malformedIdentifiersAreControlledBadRequests(){
        for(String id:List.of("bad", "", "00000000-0000-0000-0000-00000000000Z")){
            var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->JdbcWorkloadSourceGovernanceService.requireUuid(id));
            assertEquals(400,failure.getStatusCode().value());
        }
        assertDoesNotThrow(()->JdbcWorkloadSourceGovernanceService.requireUuid("00000000-0000-0000-0000-000000000001"));
    }
    @Test void missingProposalIsControlledRefusalRatherThanJdbcRowCountError(){
        var service=new JdbcWorkloadSourceGovernanceService(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(OperationRegistry.class),mock(JdbcPolicyReleaseStore.class),
            mock(OriginalAuthenticationProof.class),mock(AuthorizationSourceProofReader.class),mock(TrustedRiskFactsPort.class),
            new ObjectMapper(),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(30),mock(RegisteredWorkloadCredentialVerifier.class),audit->{});
        var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"jdbc",jdbc);
        String id="00000000-0000-0000-0000-000000000001";
        when(jdbc.queryForList("SELECT * FROM pbac_workload_source_proposal WHERE proposal_id=? FOR SHARE",id)).thenReturn(List.of());
        var failure=assertThrows(AccessDeniedException.class,()->org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"load",id));
        assertEquals("Workload proposal unavailable",failure.getMessage());
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void storedGovernanceDefinitionRetainsTargetScopeAfterExpiryAndRejectsDrift(){
        var service=new JdbcWorkloadSourceGovernanceService(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(OperationRegistry.class),mock(JdbcPolicyReleaseStore.class),
            mock(OriginalAuthenticationProof.class),mock(AuthorizationSourceProofReader.class),mock(TrustedRiskFactsPort.class),
            new ObjectMapper(),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(30),mock(RegisteredWorkloadCredentialVerifier.class),audit->{});
        var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"jdbc",jdbc);
        String id="00000000-0000-0000-0000-000000000001";
        var codec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec();
        String condition=new String(codec.encodeCondition(new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant(true)),java.nio.charset.StandardCharsets.UTF_8);
        var grant=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(0,"TENANT",7L,"test:record:edit","record",condition);
        var proof=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof(id,"worker",1,"0".repeat(64),"a".repeat(64),Instant.EPOCH,Instant.EPOCH.plusSeconds(60),"00000000-0000-0000-0000-000000000002");
        String digest=com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.definitionSha256(proof,List.of(grant));
        var signed=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof(id,proof.principalId(),proof.generation(),digest,proof.credentialDigest(),proof.startsAt(),proof.endsAt(),proof.approvalReceiptId());
        doReturn(List.of(grant)).when(jdbc).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),eq(id));
        JdbcWorkloadSourceGovernanceService.Definition result=org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"storedDefinition",signed,4L);
        assertNotNull(result); assertEquals(List.of(grant),result.grants()); assertEquals(4L,result.headRevision());
        var otherScope=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(0,"TENANT",8L,grant.action(),grant.resourceType(),condition);
        doReturn(List.of(otherScope)).when(jdbc).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),eq(id));
        assertThrows(AccessDeniedException.class,()->org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"storedDefinition",signed,4L));
        doReturn(List.of()).when(jdbc).query(anyString(),any(org.springframework.jdbc.core.RowMapper.class),eq(id));
        assertThrows(AccessDeniedException.class,()->org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"storedDefinition",signed,4L));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void everyEntryOwnsWritableRepeatableReadSpringContext(){
        var manager=new org.springframework.transaction.support.AbstractPlatformTransactionManager(){
            protected Object doGetTransaction(){return new Object();}
            protected void doBegin(Object transaction,org.springframework.transaction.TransactionDefinition definition){
                assertEquals(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ,definition.getIsolationLevel());assertFalse(definition.isReadOnly());
            }
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status){}
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status){}
        };
        var service=new JdbcWorkloadSourceGovernanceService(mock(DataSource.class),manager,mock(OperationRegistry.class),mock(JdbcPolicyReleaseStore.class),
            mock(OriginalAuthenticationProof.class),mock(AuthorizationSourceProofReader.class),mock(TrustedRiskFactsPort.class),
            new ObjectMapper(),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(30),mock(RegisteredWorkloadCredentialVerifier.class),audit->{});
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        try(var original=mockStatic(VerifiedCredentialContext.class)){
            original.when(VerifiedCredentialContext::current).thenAnswer(invocation->{
                assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly());
                assertEquals(Integer.valueOf(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ),org.springframework.transaction.support.TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
                checks.incrementAndGet();return null;
            });
            assertThrows(AccessDeniedException.class,service::list);assertThrows(AccessDeniedException.class,()->service.workloads(new WorkloadSourceUseCase.CatalogueScope("PLATFORM",null)));
            assertThrows(AccessDeniedException.class,()->service.detail("bad"));
            assertThrows(AccessDeniedException.class,()->service.propose(new WorkloadSourceUseCase.Propose("worker",0,Instant.now(),Instant.now().plusSeconds(60),List.of())));
            assertThrows(AccessDeniedException.class,()->service.approve("bad",new WorkloadSourceUseCase.Approve("bad",0)));
            assertThrows(AccessDeniedException.class,()->service.revoke(new WorkloadSourceUseCase.Revoke("bad",1,1,"test")));
        }
        assertEquals(6,checks.get());assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
    }
}
