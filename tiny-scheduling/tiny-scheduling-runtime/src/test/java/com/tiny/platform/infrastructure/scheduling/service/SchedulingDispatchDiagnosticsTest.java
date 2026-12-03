package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SchedulingDispatchDiagnosticsTest {
    private static final UUID ID=UUID.fromString("d1388ffd-22b2-4c51-adc6-8b89c5096b1c");
    @AfterEach void clear(){TransactionSynchronizationManager.clear();}

    @ParameterizedTest @ValueSource(strings={"EXECUTION_TASK_UNAVAILABLE","ORIGINAL_AUTHORIZATION_REJECTED","ORIGINAL_POLICY_REJECTED","ORIGINAL_EXECUTION_IDENTITY_UNAVAILABLE"})
    void trustedDispatchDenialPersistsOnlyTechnicalColumnsWithExactOriginalCas(String reason){
        var f=new Fixture("READY");var original=f.service.observe(f.instance).orElseThrow();
        f.service.failed(original,new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.valueOf(reason),"trusted rejection"));
        var write=f.write();assertEquals("BLOCKED",write[1]);assertEquals(reason,write[2]);assertEquals(true,write[3]);
        assertArrayEquals(new Object[]{871L,19L,2,"0",17L,ID.toString(),"a".repeat(64),4L},Arrays.copyOfRange(write,4,12));
        String sql=(String)write[0];String set=sql.substring(0,sql.indexOf(" WHERE "));
        for(String field:List.of("status=","result=","execution_active=","authorization_delegation_id=","next_retry_at=","attempt_no="))assertFalse(set.contains(field));
        assertTrue(sql.contains("status='PENDING' AND execution_active=FALSE"));assertTrue(sql.contains("NOT EXISTS(SELECT 1 FROM scheduling_handler_execution"));
        assertTrue(sql.contains("dispatch_revision=? AND dispatch_state<>'BLOCKED'"));assertTrue(sql.contains("BINARY authorization_delegation_id <=> BINARY ?"));assertTrue(sql.contains("SHA2(CONCAT("));
        verifyNoInteractions(f.authorization);assertEquals("PENDING",f.instance.getStatus());assertEquals(ID.toString(),f.instance.getAuthorizationDelegationId());
    }
    @Test void originalFailureRequiresMatchingDelegationAndUnknownOrTransientFailuresKeepBoundedRetry(){
        var f=new Fixture("READY");var original=f.service.observe(f.instance).orElseThrow();var now=Instant.parse("2026-11-10T00:00:00Z");
        for(var failure:List.of(new DelegationAuthority.OriginalDelegationExpired(ID,now,now),new DelegationAuthority.OriginalDelegationUnavailable(ID,DelegationAuthority.OriginalDelegationUnavailable.Reason.BINDING_CHANGED))){
            assertTrue(SchedulingDispatchDiagnostics.reason(original,failure).startsWith("ORIGINAL_DELEGATION_"));
        }
        for(RuntimeException failure:List.of(new SecurityException("live lease"),new IllegalStateException("Delegation expired"),
                new org.springframework.dao.TransientDataAccessResourceException("temporary"),new DelegationAuthority.OriginalDelegationUnavailable(UUID.randomUUID(),DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND))){
            clearInvocations(f.jdbc);f.service.failed(original,failure);var write=f.write();assertEquals("RETRY",write[1]);assertEquals("DISPATCH_RETRY_REQUIRED",write[2]);assertEquals(false,write[3]);assertTrue(((String)write[0]).contains("LEAST(300,POW(2,"));
        }
    }
    @Test void noDiagnosticCanCommitInsideTheFailedBusinessTransaction(){
        var f=new Fixture("READY");var original=f.service.observe(f.instance).orElseThrow();clearInvocations(f.jdbc);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(IllegalStateException.class,()->f.service.failed(original,new SecurityException()));verifyNoInteractions(f.jdbc);
        verifyNoInteractions(f.manager);
    }
    @Test void diagnosticWriteOwnsAnIndependentTransactionAndCommitsOnlyAfterTheCas(){
        var f=new Fixture("READY");var original=f.service.observe(f.instance).orElseThrow();
        f.service.failed(original,new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED,"trusted rejection"));
        var order=inOrder(f.manager,f.jdbc);
        order.verify(f.manager).getTransaction(argThat(definition->definition.getPropagationBehavior()==org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW&&definition.getTimeout()==5));
        order.verify(f.jdbc).update(anyString(),any(Object[].class));
        order.verify(f.manager).commit(any());verify(f.manager,never()).rollback(any());
    }
    @Test void activeTransactionWithoutSynchronizationCannotUseTheDispatchCallbackAsAnEscape(){
        var f=new Fixture("READY");TransactionSynchronizationManager.setActualTransactionActive(true);
        var dispatch=mock(Runnable.class);
        assertThrows(IllegalStateException.class,()->f.service.afterCommit(dispatch));
        verifyNoInteractions(dispatch,f.manager,f.jdbc);
    }
    @Test void staleObservationCannotBeUsedForAnotherAttemptOrOriginalIdentity(){
        for(String field:List.of("attempt_no","command_revision","authorization_subject_id","authorization_delegation_id")){
            var f=new Fixture("READY");f.row.put(field,field.equals("authorization_delegation_id")?UUID.randomUUID().toString():999L);
            assertTrue(f.service.observe(f.instance).isEmpty());
        }
    }
    @Test void blockedAttemptCannotReachReservationEvenThroughImmediateDispatch(){
        var f=new Fixture("BLOCKED");TransactionSynchronizationManager.setActualTransactionActive(true);
        assertFalse(f.service.lockAndAllow(f.instance));verifyNoInteractions(f.authorization);
    }
    @Test void recoveryRequiresTheExistingCurrentNativeControlCommand(){
        var f=new Fixture("BLOCKED");TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(AccessDeniedException.class,()->f.service.recoverNodeTrigger(f.instance));verifyNoInteractions(f.jdbc,f.authorization);
    }
    @Test void authorizedNodeTriggerRevalidatesTheOriginalBeforeAndAfterExactDiagnosticRecovery(){
        var f=new Fixture("BLOCKED");withNodeCommand(()->{
            when(f.jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
            var recovery=f.service.recoverNodeTrigger(f.instance).orElseThrow();assertEquals(4,recovery.previousRevision());assertEquals(5,recovery.revision());
            var order=inOrder(f.authorization,f.jdbc);
            order.verify(f.jdbc).queryForList(endsWith("FOR UPDATE"),eq(871L),eq(19L));
            order.verify(f.authorization).authorize(f.instance,DelegationAuthority.Stage.DISPATCH);
            order.verify(f.jdbc).update(contains("dispatch_state='READY'"),eq(871L),eq(19L),eq(2),eq("0"),eq(4L));
            order.verify(f.authorization).authorize(f.instance,DelegationAuthority.Stage.FINAL_COMMIT);
            assertEquals(ID.toString(),f.instance.getAuthorizationDelegationId());assertEquals("PENDING",f.instance.getStatus());
        });
    }
    @Test void expiredOrRevokedOriginalCannotBeReplacedByTheNodeControlPermission(){
        var f=new Fixture("BLOCKED");doThrow(new AccessDeniedException("original execution unavailable")).when(f.authorization).authorize(f.instance,DelegationAuthority.Stage.DISPATCH);
        withNodeCommand(()->assertThrows(AccessDeniedException.class,()->f.service.recoverNodeTrigger(f.instance)));
        verify(f.jdbc,never()).update(anyString(),any(Object[].class));verify(f.authorization,never()).submit(any(),any());verify(f.authorization,never()).claim(any(),any());
    }
    @Test void changedDiagnosticDuringRecoveryRejectsWithoutASecondAuthorizationOrLeaseChange(){
        var f=new Fixture("BLOCKED");withNodeCommand(()->assertThrows(AccessDeniedException.class,()->f.service.recoverNodeTrigger(f.instance)));
        verify(f.authorization,never()).authorize(any(),eq(DelegationAuthority.Stage.FINAL_COMMIT));verify(f.authorization,never()).claim(any(),any());
    }
    @Test void diagnosticRevisionChangesDoNotRewriteExecutionBindingsAndRecoveredOriginalCanActuallyReserve(){
        var f=new Fixture("BLOCKED");var original=mock(DelegationAuthority.class);var leases=mock(SchedulingExecutionLeaseStore.class);
        var resources=mock(SchedulingInstanceResourceResolver.class);when(resources.operationRegistry()).thenReturn(com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        when(resources.current(871L,19L)).thenReturn(new SchedulingInstanceResourceResolver.Actual(871,19L,"1","a".repeat(64),Map.of()));
        var authority=new SchedulingInstanceAuthorization(new SchedulingDelegatedExecution(original,leases),resources,"scheduling-worker",mock(DataSource.class),original);
        ReflectionTestUtils.setField(f.service,"authorization",authority);
        var task=new com.tiny.platform.infrastructure.scheduling.model.SchedulingTask();task.setId(860L);task.setCode("dispatch-fixture");task.setName("Dispatch fixture");task.setParams("{}");task.setExecutor("test");task.setConcurrencyPolicy("PARALLEL");task.setBlockStrategy("WAIT");
        var type=new com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskType();type.setExecutor("test");
        f.instance.setTaskId(860L);f.instance.setExecutionSnapshot(new ObjectMapper().writeValueAsString(com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot.from(task,type)));
        String fixedInput=f.instance.getExecutionSnapshot();
        when(original.revalidate(eq(ID),anyList(),eq("scheduling-worker"),any())).thenAnswer(call->{
            List<DelegationAuthority.Binding> bindings=call.getArgument(1);assertEquals(2,bindings.size());
            for(var binding:bindings){assertEquals("1",binding.resourceRevision(),"Original execution binds definition revision, never mutable instance command revision");assertEquals("a".repeat(64),binding.inputHash());assertEquals(17,binding.subjectId());assertEquals(19L,binding.scopeId());}
            return null;
        });
        when(f.jdbc.update(contains("dispatch_state='READY'"),any(Object[].class))).thenAnswer(call->{
            f.row.put("dispatch_state","READY");f.row.put("dispatch_ready",true);f.row.put("dispatch_revision",5L);f.row.put("command_revision",1L);return 1;
        });
        withNodeCommand(()->assertTrue(f.service.recoverNodeTrigger(f.instance).isPresent()));
        // Simulate the current repository read after commit, including the existing MySQL revision trigger.
        ReflectionTestUtils.setField(f.instance,"commandRevision",1L);
        var instances=mock(SchedulingTaskInstanceRepository.class);when(instances.reserveTaskInstance(eq(871L),eq("RESERVED"),anyString(),any())).thenReturn(1);
        var worker=new TaskWorkerService(instances,null,mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskRepository.class),null,null,null,null,null,null,new ObjectMapper(),mock(ExecutorService.class),mock(ExecutorService.class));
        ReflectionTestUtils.setField(worker,"instanceAuthorization",authority);ReflectionTestUtils.setField(worker,"dispatchDiagnostics",f.service);
        when(leases.claim(eq(871L),eq(ID),eq("scheduling-worker"),eq(worker.getWorkerId()),eq("a".repeat(64)),any())).thenReturn(new SchedulingExecutionLease(871,ID,"scheduling-worker",worker.getWorkerId(),1,Instant.parse("2100-01-01T00:00:00Z"),"a".repeat(64)));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{assertTrue(worker.reserveTask(f.instance));}finally{TransactionSynchronizationManager.clear();}
        verify(original,times(4)).revalidate(eq(ID),anyList(),eq("scheduling-worker"),any());verify(original,never()).capture(any(),any(),anyString());verify(original,never()).derive(any(),any(),any(),any());
        assertEquals(ID,f.instance.getExecutionLease().delegationId());assertEquals(ID.toString(),f.instance.getAuthorizationDelegationId());assertEquals(fixedInput,f.instance.getExecutionSnapshot());
    }
    @Test void workerRecordsReservationFailureAfterRollbackAndNeverDispatches(){
        var instance=new Fixture("READY").instance;instance.setScheduledAt(LocalDateTime.of(2000,1,1,0,0));
        var instances=mock(SchedulingTaskInstanceRepository.class);when(instances.findById(871L)).thenReturn(Optional.of(instance));
        var dependencies=mock(DependencyCheckerService.class);when(dependencies.checkDependencies(instance)).thenReturn(true);
        var executionPool=mock(ExecutorService.class);var dispatchPool=mock(ExecutorService.class);
        var worker=new TaskWorkerService(instances,null,null,null,null,null,null,null,dependencies,new ObjectMapper(),executionPool,dispatchPool);
        var self=mock(TaskWorkerService.class);var diagnostics=mock(SchedulingDispatchDiagnostics.class);
        var observed=new SchedulingDispatchDiagnostics.Attempt(871L,19L,2,"0",17L,ID.toString(),"a".repeat(64),4,"READY",null,true);
        var denied=new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED,"denied");
        when(diagnostics.observe(instance)).thenReturn(Optional.of(observed));when(self.reserveTask(instance)).thenThrow(denied);
        ReflectionTestUtils.setField(worker,"self",self);ReflectionTestUtils.setField(worker,"dispatchDiagnostics",diagnostics);
        worker.dispatchReadyInstance(871L);
        var order=inOrder(self,diagnostics);order.verify(diagnostics).observe(instance);order.verify(self).reserveTask(instance);order.verify(diagnostics).failed(observed,denied);
        verifyNoInteractions(dispatchPool,executionPool);verify(instances,never()).save(any());assertEquals("PENDING",instance.getStatus());
    }
    private static void withNodeCommand(Runnable work){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var claim=new DelegationAuthority.Binding(17,"TENANT",19L,"scheduling:node:trigger","scheduling-execution","control-instance:871","0","a".repeat(64));
        try(var templates=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
            if(call.getMethod().getName().equals("queryForList"))return List.of(Map.of("status","PENDING","revision",0L));return RETURNS_DEFAULTS.answer(call);
        }));var control=NativeControlTransition.begin(mock(DataSource.class),List.of(claim),"node-trigger",871)){
            control.authorize(mock(DelegationAuthority.class),UUID.randomUUID(),"scheduling-worker","node-trigger",77);work.run();
        }finally{TransactionSynchronizationManager.clear();}
    }
    private static final class Fixture {
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final SchedulingInstanceAuthorization authorization=mock(SchedulingInstanceAuthorization.class);
        final org.springframework.transaction.PlatformTransactionManager manager=mock(org.springframework.transaction.PlatformTransactionManager.class);
        final SchedulingDispatchDiagnostics service=new SchedulingDispatchDiagnostics(mock(DataSource.class),authorization,manager);
        final SchedulingTaskInstance instance=new SchedulingTaskInstance();final Map<String,Object> row=new HashMap<>();
        Fixture(String state){
            when(manager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus(true));
            instance.setId(871L);instance.setAttemptNo(2);instance.setTenantId(19L);instance.setChainRunId(77L);instance.setAuthorizationSubjectId(17L);instance.setAuthorizationDelegationId(ID.toString());
            row.put("id",871L);row.put("tenant_id",19L);row.put("attempt_no",2);row.put("command_revision",0L);row.put("authorization_subject_id",17L);row.put("authorization_delegation_id",ID.toString());row.put("dispatch_revision",4L);row.put("dispatch_state",state);row.put("dispatch_reason","ORIGINAL_POLICY_REJECTED");row.put("dispatch_ready",!state.equals("BLOCKED"));row.put("input_fingerprint","a".repeat(64));
            when(jdbc.queryForList(anyString(),eq(871L),eq(19L))).thenReturn(List.of(row));ReflectionTestUtils.setField(service,"jdbc",jdbc);
        }
        Object[] write(){return mockingDetails(jdbc).getInvocations().stream().filter(call->call.getMethod().getName().equals("update")).findFirst().orElseThrow().getArguments();}
    }
}
