package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real instance/delegation authorization through the production reconciliation rollback and diagnostic CAS. */
class HandlerAuthorizationReconciliationTest {
    private static final UUID DELEGATION=UUID.fromString("d1388ffd-22b2-4c51-adc6-8b89c5096b1c");
    private static final Instant UNTIL=Instant.parse("2100-01-01T00:00:00Z");
    @AfterEach void clear(){TransactionSynchronizationManager.clear();}

    @ParameterizedTest @ValueSource(strings={"subject disabled","source revoked","policy denied","required attribute unknown"})
    void currentAuthorityDenialBlocksWithoutReauthorizationOrBusinessMutation(String explanation){
        var f=new Fixture();f.authorityFailure(new AccessDeniedException(explanation));
        f.service.reconcile();f.assertBlocked("ORIGINAL_AUTHORIZATION_REJECTED");
        verify(f.authority).revalidate(eq(DELEGATION),anyList(),eq("scheduling-worker"),eq(DelegationAuthority.Stage.CHECKPOINT));
        verify(f.leases,never()).renew(any(),any());
    }
    @ParameterizedTest @ValueSource(strings={"DENY","INDETERMINATE","NOT_APPLICABLE"})
    void actualPdpRejectionTypesStopAutomaticRetryWithoutChangingTheirDecision(String outcome){
        var f=new Fixture();var decision=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
            com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.valueOf(outcome),"CURRENT_POLICY_REJECTED",Set.of(),Set.of(),Set.of());
        f.authorityFailure(new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(decision));
        f.service.reconcile();f.assertBlocked("ORIGINAL_POLICY_REJECTED");
    }
    @Test void missingOriginalIdentityBlocksBeforeConsultingAnotherIdentity(){
        var f=new Fixture();f.instance.setAuthorizationSubjectId(null);
        f.service.reconcile();f.assertBlocked("ORIGINAL_EXECUTION_IDENTITY_UNAVAILABLE");verifyNoInteractions(f.authority,f.leases);
    }
    @Test void invalidPersistedNativeInputIsClassifiedAtItsValidatorRatherThanByAnExceptionMessage(){
        for(String document:Arrays.asList(null,"{}","not-json")){
            var f=new Fixture();f.instance.setExecutionSnapshot(document);
            f.service.reconcile();f.assertBlocked("EXECUTION_INPUT_UNAVAILABLE");verifyNoInteractions(f.authority,f.leases);
        }
    }
    @Test void storedOriginalAbsenceAndBindingDriftAreBlockedWithoutClaimingExpiry(){
        for(var reason:DelegationAuthority.OriginalDelegationUnavailable.Reason.values()){
            var f=new Fixture();f.authorityFailure(new DelegationAuthority.OriginalDelegationUnavailable(DELEGATION,reason));
            f.service.reconcile();f.assertBlocked("ORIGINAL_DELEGATION_"+(reason==DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND?"NOT_FOUND":"BINDING_CHANGED"));
        }
    }
    @Test void unrelatedOriginalFailureCannotBlockCurrentCapability(){
        var f=new Fixture();f.authorityFailure(new DelegationAuthority.OriginalDelegationUnavailable(UUID.randomUUID(),DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND));
        f.service.reconcile();assertEquals("RETRY",f.diagnostic[1]);assertNull(f.diagnostic[12]);f.assertNoBusinessWrites();
    }
    @ParameterizedTest @ValueSource(strings={"disabled","missing-task","cancelled","graph-unpublished","input-missing"})
    void realCurrentObjectChecksProduceAccurateBlockingReasons(String scenario){
        var f=new Fixture();var db=mock(JdbcTemplate.class);
        var actual=new SchedulingInstanceResourceResolver(mock(DataSource.class),f.operations);
        ReflectionTestUtils.setField(actual,"jdbc",db);f.replaceResolver(actual);
        var row=new HashMap<String,Object>();row.put("id",871L);row.put("node_type","TASK");row.put("enabled",true);row.put("executor","test");row.put("execution_snapshot","{}");row.put("revision",1L);
        String reason=switch(scenario){
            case "disabled"->{row.put("enabled",false);yield "EXECUTION_TASK_UNAVAILABLE";}
            case "missing-task"->{row.remove("executor");yield "EXECUTION_TASK_UNAVAILABLE";}
            case "cancelled"->{row.put("run_status","CANCELLED");yield "EXECUTION_RUN_CANCELLED";}
            case "graph-unpublished"->{row.put("chain_id",41L);yield "EXECUTION_GRAPH_UNAVAILABLE";}
            default->{row.remove("execution_snapshot");yield "EXECUTION_INPUT_UNAVAILABLE";}
        };
        when(db.queryForList(contains(" bytes FROM "),eq(871L),eq(19L))).thenReturn(List.of(Map.of("bytes",1L)));
        when(db.queryForList(startsWith("SELECT i.id"),eq(871L),eq(19L))).thenReturn(List.of(row));
        f.service.reconcile();f.assertBlocked(reason);verifyNoInteractions(f.authority,f.leases);
    }
    @Test void transientDatabaseUnknownProgramFailureAndLeaseContentionRemainRetryable(){
        for(RuntimeException failure:List.of(new org.springframework.dao.TransientDataAccessResourceException("temporary"),
                new IllegalStateException("Delegation expired"),new AccessDeniedException("wrapped database",new org.springframework.dao.TransientDataAccessResourceException("temporary")))) {
            var f=new Fixture();f.authorityFailure(failure);f.service.reconcile();
            assertEquals("RETRY",f.diagnostic[1]);assertEquals("RECONCILIATION_RETRY_REQUIRED",f.diagnostic[2]);assertFalse((Boolean)f.diagnostic[3]);f.assertNoBusinessWrites();
        }
        var f=new Fixture();doThrow(new SecurityException("lease superseded")).when(f.leases).requireCurrent(any());
        f.service.reconcile();assertEquals("RETRY",f.diagnostic[1]);verifyNoInteractions(f.authority);f.assertNoBusinessWrites();
    }
    @ParameterizedTest @ValueSource(strings={"epoch","deadline","worker","delegation","input"})
    void rolledBackFailureCannotBlockAChangedLeaseEvenWithSamePhysicalEpochAndReconciliationRevision(String changed){
        var f=new Fixture();f.authorityFailure(new AccessDeniedException("current policy rejected"));
        var previous=f.lease;
        var replacement=new SchedulingExecutionLeaseReference(previous.instanceId(),changed.equals("delegation")?UUID.randomUUID():previous.delegationId(),
            previous.principal(),changed.equals("worker")?"worker-b":previous.worker(),changed.equals("epoch")?previous.epoch()+1:previous.epoch(),
            changed.equals("deadline")?previous.until().plusSeconds(1):previous.until(),changed.equals("input")?"b".repeat(64):previous.inputHash());
        f.afterRollback=()->f.persistedLease=f.mapper.writeValueAsString(replacement);
        f.service.reconcile();assertEquals("BLOCKED",f.diagnostic[1]);assertEquals(0,f.diagnosticChanges);
        assertEquals(f.mapper.readTree(f.mapper.writeValueAsString(previous)),f.mapper.readTree((String)f.diagnostic[13]));
        f.assertNoBusinessWrites();
    }
    @Test void handlerCannotForgeTheTypedPlatformDenial(){
        var f=new Fixture();var handler=mock(JobHandler.class);
        f.instance.setExecutionLease(f.lease);f.authorityFailure(new AccessDeniedException("platform denial"));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var forged=assertThrows(SchedulingAuthorizationFailure.class,()->f.authorization.checkpoint(f.instance));
        TransactionSynchronizationManager.setActualTransactionActive(false);assertNotNull(forged.lease());
        doReturn(null).when(f.authority).revalidate(any(),anyList(),anyString(),any());
        when(handler.allowedScopes()).thenReturn(Set.of("TENANT:19"));
        when(handler.capabilities()).thenReturn(new JobHandler.Capabilities(JobHandler.Mode.HTTP,JobHandler.ResultMode.POLL,true,false));
        when(f.registry.find("test")).thenReturn(Optional.of(new TaskExecutorRegistry.ManagedExecutor(handler)));
        when(f.jdbc.queryForObject(contains("SELECT phase"),eq(String.class),any(),any(),any())).thenReturn("RUNNING");
        try{when(handler.query(anyLong(),anyInt(),any(),any())).thenThrow(forged);}
        catch(Exception failure){throw new AssertionError(failure);}
        f.service.reconcile();
        try{verify(handler).query(eq(871L),eq(2),eq(19L),isNull());}catch(Exception failure){throw new AssertionError(failure);}
        assertNotNull(f.diagnostic,"Actual handler failure must reach reconciliation diagnostics");assertEquals("RETRY",f.diagnostic[1]);assertNull(f.diagnostic[12]);
        verify(f.worker,never()).completeHandler(any(),any(),any());
    }
    @Test void aValidCallbackSecretDoesNotOverrideCurrentAuthorizationDenial()throws Exception{
        var f=new Fixture();String token="test-bound-callback-secret";
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        when(f.jdbc.queryForList(contains("SELECT callback_hash"),eq(String.class),eq(871L),eq(2),eq(19L))).thenReturn(List.of(hash));
        f.authorityFailure(new AccessDeniedException("original source revoked"));
        var failure=assertThrows(SchedulingAuthorizationFailure.class,()->f.service.callback(871L,2,19L,token,new JobHandler.Observation(JobHandler.Phase.SUCCESS,"remote",Map.of("done",true),null)));
        assertEquals(SchedulingAuthorizationFailure.Reason.ORIGINAL_AUTHORIZATION_REJECTED,failure.reason());
        assertNull(f.diagnostic,"Callback must reject; only the owned reconciliation loop writes technical diagnostics after rollback");
        f.assertNoBusinessWrites();verify(f.manager).rollback(any());
    }

    @SuppressWarnings("unchecked") private static final class Fixture {
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);
        final ObjectMapper mapper=new ObjectMapper();
        final SchedulingTaskInstanceRepository instances=mock(SchedulingTaskInstanceRepository.class);
        final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
        final DelegationAuthority authority=mock(DelegationAuthority.class);
        final SchedulingExecutionLeaseStore leases=mock(SchedulingExecutionLeaseStore.class);
        final SchedulingInstanceResourceResolver resources=mock(SchedulingInstanceResourceResolver.class);
        final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operations=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        final SchedulingTaskInstance instance=new SchedulingTaskInstance();
        final SchedulingExecutionLeaseReference lease=new SchedulingExecutionLeaseReference(871,DELEGATION,"scheduling-worker","worker-a",7,UNTIL,"a".repeat(64));
        final TaskWorkerService worker=mock(TaskWorkerService.class);
        final TaskExecutorRegistry registry=mock(TaskExecutorRegistry.class);
        final HandlerExecutionService service;
        SchedulingInstanceAuthorization authorization;
        String persistedLease=mapper.writeValueAsString(lease);Object[] diagnostic;int diagnosticChanges;Runnable afterRollback=()->{};
        Fixture(){
            instance.setId(871L);instance.setAttemptNo(2);instance.setTenantId(19L);instance.setNodeType("TASK");instance.setStatus("RUNNING");instance.setAuthorizationSubjectId(17L);instance.setAuthorizationDelegationId(DELEGATION.toString());
            var task=new SchedulingTask();task.setId(860L);task.setCode("reconciliation-fixture");task.setName("Reconciliation fixture");task.setParams("{}");task.setExecutor("test");task.setBlockStrategy("WAIT");
            var type=new SchedulingTaskType();type.setExecutor("test");instance.setTaskId(860L);instance.setExecutionSnapshot(mapper.writeValueAsString(SchedulingTaskExecutionSnapshot.from(task,type)));
            when(instances.findById(871L)).thenReturn(Optional.of(instance));
            var row=new HashMap<String,Object>();row.put("instance_id",871L);row.put("attempt_no",2);row.put("tenant_id",19L);row.put("handler_id","test");row.put("execution_epoch",3L);row.put("reconcile_revision",4L);
            when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
            when(jdbc.queryForList(anyString(),eq(String.class),any(),any(),any())).thenAnswer(call->List.of(persistedLease));
            when(manager.getTransaction(any())).thenAnswer(call->{TransactionSynchronizationManager.setActualTransactionActive(true);return new SimpleTransactionStatus();});
            doAnswer(call->{TransactionSynchronizationManager.setActualTransactionActive(false);return null;}).when(manager).commit(any());
            doAnswer(call->{TransactionSynchronizationManager.setActualTransactionActive(false);afterRollback.run();return null;}).when(manager).rollback(any());
            when(jdbc.update(contains("reconcile_reason=?"),any(Object[].class))).thenAnswer(call->{
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"Diagnostic must follow rollback");diagnostic=call.getArguments();
                boolean matches=diagnostic[13]==null||mapper.readTree((String)diagnostic[13]).equals(mapper.readTree(persistedLease));
                if(matches)diagnosticChanges++;return matches?1:0;
            });
            when(resources.current(871L,19L)).thenReturn(new SchedulingInstanceResourceResolver.Actual(871,19L,"1","a".repeat(64),Map.of()));
            when(resources.operationRegistry()).thenReturn(operations);
            when(leases.renew(any(),any())).thenAnswer(call->call.getArgument(0));
            ObjectProvider<TaskWorkerService> workers=mock(ObjectProvider.class);when(workers.getObject()).thenReturn(worker);when(worker.getWorkerId()).thenReturn("worker-a");
            ObjectProvider<TaskExecutorRegistry> registries=mock(ObjectProvider.class);when(registries.getObject()).thenReturn(registry);when(registry.find("test")).thenReturn(Optional.empty());
            service=new HandlerExecutionService(jdbc,mapper,registries,workers,instances,manager);replaceResolver(resources);
        }
        void replaceResolver(SchedulingInstanceResourceResolver resolver){
            authorization=new SchedulingInstanceAuthorization(new SchedulingDelegatedExecution(authority,leases),resolver,"scheduling-worker",mock(DataSource.class),authority);
            ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
        }
        void authorityFailure(RuntimeException failure){doThrow(failure).when(authority).revalidate(any(),anyList(),anyString(),any());}
        void assertBlocked(String reason){
            assertEquals("BLOCKED",diagnostic[1]);assertEquals(reason,diagnostic[2]);assertEquals(true,diagnostic[3]);assertEquals(1,diagnosticChanges);
            assertEquals(871L,diagnostic[4]);assertEquals(2,diagnostic[5]);assertEquals(19L,diagnostic[6]);assertEquals(3L,diagnostic[7]);assertEquals(4L,diagnostic[8]);
            assertEquals(DELEGATION.toString(),diagnostic[10]);assertEquals(mapper.readTree(persistedLease),mapper.readTree((String)diagnostic[13]));
            String sql=(String)diagnostic[0];assertTrue(sql.contains("authorization_lease=CAST(? AS JSON)"));assertTrue(sql.contains("consumed=FALSE AND reconcile_revision=? AND reconcile_state<>'BLOCKED'"));
            var order=inOrder(manager,jdbc);order.verify(manager).rollback(any());order.verify(jdbc).update(contains("reconcile_reason=?"),any(Object[].class));
            assertNoBusinessWrites();
        }
        void assertNoBusinessWrites(){
            for(var call:mockingDetails(jdbc).getInvocations())if(call.getMethod().getName().equals("update")){
                String sql=(String)call.getArguments()[0];assertTrue(sql.contains("reconcile_reason=?"),sql);
                String changes=sql.substring(0,sql.indexOf(" WHERE "));
                for(String field:List.of("consumed=","phase=","result_json=","execution_active=","authorization_lease="))assertFalse(changes.contains(field),field);
            }
            verify(instances,never()).save(any());verify(worker,never()).completeHandler(any(),any(),any());
            verify(authority,never()).capture(any(),any(),anyString());verify(authority,never()).derive(any(),any(),any(),any());
            assertEquals("RUNNING",instance.getStatus());
        }
    }
}
