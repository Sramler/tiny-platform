package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** SQL contract/CAS component tests; JDBC results are fixtures, not MySQL execution evidence. */
class ControlNodeDiagnosticsTest {
    @Test void cleanupCandidateComparesPersistedEnumsExactlyAcrossTableCollations(){
        String sql=SchedulingDispatchDiagnostics.controlCandidate("instance","run","diagnostic");
        assertTrue(sql.contains("CAST(diagnostic.parent_status AS BINARY)=CAST(run.status AS BINARY)"));
        assertFalse(sql.contains("diagnostic.parent_status=run.status"));
        // The exact identity, tenant, generation and due-state restrictions still apply.
        for(String predicate:List.of("diagnostic.parent_run_id=run.id","diagnostic.tenant_id <=> instance.tenant_id","diagnostic.child_run_id=instance.child_run_id","diagnostic.state IN ('READY','RETRY')"))assertTrue(sql.contains(predicate));
    }
    @AfterEach void clean(){TransactionSynchronizationManager.clear();}
    @Test void runningControlFailureKeepsBusinessStateChildIdentityLeaseAndTimeoutClock(){
        var f=new Fixture("RUNNING","RUNNING");var original=f.observe().orElseThrow();
        assertEquals(1,f.service.failedControl(original,Fixture.failure()));
        var write=f.updates().getLast();String sql=write[0].toString(),set=sql.substring(0,sql.indexOf(" WHERE "));
        assertTrue(set.contains("updated_at=updated_at"));assertEquals("BLOCKED",write[1]);
        for(String key:List.of("status=","result=","execution_active=","child_run_id=","authorization_delegation_id="))assertFalse(set.contains(key));
        String witness=f.queries.stream().filter(q->q.contains("AND attempt_no=? AND command_revision=?")).findFirst().orElseThrow();
        for(String key:List.of("authorization_subject_id <=> ?","BINARY authorization_delegation_id <=> BINARY ?","chain_version_id=?","node_type=?","status=?","child_run_id <=> ?","execution_active=?","dispatch_revision=?"))assertTrue(witness.contains(key));
        assertEquals("RUNNING",f.row.get("status"));assertEquals(201L,f.row.get("child_run_id"));verifyNoInteractions(f.authorization);
    }
    @ParameterizedTest @ValueSource(strings={"SUCCESS","FAILED","SKIPPED"})
    void completedHistoricalSubchainIsNotAControlOrCleanupCandidate(String status){
        var f=new Fixture("CANCELLED",status);assertTrue(f.observe().isEmpty());assertTrue(f.updates().isEmpty());verifyNoInteractions(f.authorization);
    }
    @Test void historicalCancelledNodeWithSettledChildAndNoCleanupWorkIsANoOp(){
        var f=new Fixture("CANCELLED","CANCELLED");f.childStatus="SUCCESS";assertTrue(f.observe().isEmpty());assertTrue(f.updates().isEmpty());
    }
    @ParameterizedTest @ValueSource(strings={"UNKNOWN","PAUSED","RUNNING","SCHEDULED"})
    void onlyExplicitTerminalChildStatusesCanEstablishCleanupCompletion(String status){
        var f=new Fixture("CANCELLED","CANCELLED");f.childStatus=status;
        TransactionSynchronizationManager.setActualTransactionActive(true);assertTrue(f.service.childPending(201L,19L));
    }
    @Test void missingOrNullChildStatusCannotEstablishCleanupCompletion(){
        var f=new Fixture("CANCELLED","CANCELLED");TransactionSynchronizationManager.setActualTransactionActive(true);
        f.childMissing=true;assertTrue(f.service.childPending(201L,19L));f.childMissing=false;f.childStatus=null;assertTrue(f.service.childPending(201L,19L));
    }
    @Test void cleanupDenialUsesItsOwnGenerationAndNeverClearsNormalBlocked(){
        var f=new Fixture("CANCELLED","CANCELLED");f.row.put("dispatch_state","BLOCKED");f.row.put("diagnostic_ready",false);
        var original=f.observe().orElseThrow();assertTrue(original.cleanup());assertTrue(original.ready());
        assertEquals(1,f.service.failedControl(original,Fixture.failure()));
        assertEquals("BLOCKED",f.row.get("dispatch_state"));assertTrue(f.updates().stream().noneMatch(call->call[0].toString().startsWith("UPDATE scheduling_task_instance")));
        assertTrue(f.updates().stream().anyMatch(call->call[0].toString().contains("UPDATE scheduling_control_cleanup_diagnostic")));
    }
    @ParameterizedTest @ValueSource(strings={"stateGeneration","runRevision","parentStatus","lease","instance","handler"})
    void staleFailureCannotApplyAfterCurrentExecutionOrCleanupStateChanged(String changed){
        var f=new Fixture("CANCELLED","RUNNING");var original=f.observe().orElseThrow();
        switch(changed){case "stateGeneration"->f.run.put("control_state_revision",2L);case "runRevision"->f.run.put("lock_version",3L);case "parentStatus"->f.run.put("status","FAILED");case "lease"->f.lease="new-lease";case "instance"->f.instanceMatches=false;case "handler"->f.handler=true;default->throw new AssertionError();}
        assertEquals(0,f.service.failedControl(original,Fixture.failure()));assertTrue(f.updates().isEmpty());
    }
    @Test void metadataOnlyRunRevisionDoesNotCreateANewCleanupGenerationOrResetItsBlockedState(){
        var f=new Fixture("CANCELLED","CANCELLED");f.cleanup=Fixture.cleanup("BLOCKED",4L);f.run.put("lock_version",9L);
        var current=f.observe().orElseThrow();assertFalse(current.ready());assertEquals(1,current.run().stateRevision());assertEquals(4,current.revision());assertTrue(f.updates().isEmpty());
    }
    @Test void aCompletedCleanupWritesOnlyItsDiagnosticInTheOwningNodeTransaction(){
        var f=new Fixture("CANCELLED","CANCELLED");var original=f.observe().orElseThrow();
        TransactionSynchronizationManager.setActualTransactionActive(true);f.service.completedCleanup(original);
        assertTrue(f.updates().stream().allMatch(call->call[0].toString().contains("scheduling_control_cleanup_diagnostic")));verifyNoInteractions(f.authorization);
    }
    @Test void controlFailureCannotEscapeAnUncommittedBusinessTransaction(){
        var f=new Fixture("RUNNING","PENDING");var original=f.observe().orElseThrow();TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(IllegalStateException.class,()->f.service.failedControl(original,Fixture.failure()));assertTrue(f.updates().isEmpty());verifyNoInteractions(f.manager);
    }
    static final class Fixture {
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
        final SchedulingInstanceAuthorization authorization=mock(SchedulingInstanceAuthorization.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        final SchedulingDispatchDiagnostics service=new SchedulingDispatchDiagnostics(mock(DataSource.class),authorization,manager);
        final SchedulingTaskInstance instance=new SchedulingTaskInstance();final Map<String,Object> row=new HashMap<>(),run=new HashMap<>();final List<String> queries=new ArrayList<>();
        Map<String,Object> cleanup;String lease="original-lease",childStatus="RUNNING";boolean instanceMatches=true,handler,childMissing;
        Fixture(String runStatus,String status){
            instance.setId(871L);instance.setTenantId(19L);instance.setAttemptNo(2);instance.setChainRunId(70L);instance.setChainVersionId(71L);instance.setNodeCode("sub");instance.setNodeType("SUBCHAIN");instance.setStatus(status);instance.setChildRunId(201L);instance.setAuthorizationSubjectId(17L);instance.setAuthorizationDelegationId("d1388ffd-22b2-4c51-adc6-8b89c5096b1c");
            row.put("id",871L);row.put("tenant_id",19L);row.put("attempt_no",2);row.put("command_revision",0L);row.put("authorization_subject_id",17L);row.put("authorization_delegation_id",instance.getAuthorizationDelegationId());row.put("dispatch_revision",0L);row.put("dispatch_state","READY");row.put("chain_run_id",70L);row.put("chain_version_id",71L);row.put("node_code","sub");row.put("node_type","SUBCHAIN");row.put("status",status);row.put("child_run_id",201L);row.put("execution_active",false);row.put("input_fingerprint","a".repeat(64));row.put("diagnostic_ready",true);
            run.put("status",runStatus);run.put("lock_version",2L);run.put("control_state_revision",1L);run.put("chain_version_id",71L);
            when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus(true));ReflectionTestUtils.setField(service,"jdbc",jdbc);
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);queries.add(sql);
                if(sql.startsWith("SELECT id,tenant_id"))return List.of(row);
                if(sql.startsWith("SELECT parent_run_id"))return cleanup==null?List.of():List.of(cleanup);
                if(sql.startsWith("SELECT SHA2"))return List.of(Map.of("fingerprint",lease));
                if(sql.startsWith("SELECT status,lock_version"))return List.of(run);
                if(sql.startsWith("SELECT id FROM scheduling_handler"))return handler?List.of(Map.of("id",5L)):List.of();
                if(sql.startsWith("SELECT id FROM scheduling_task_instance WHERE id="))return instanceMatches?List.of(Map.of("id",871L)):List.of();
                if(sql.startsWith("SELECT status FROM scheduling_chain_run")){if(childMissing)return List.of();var child=new HashMap<String,Object>();child.put("status",childStatus);return List.of(child);}
                if(sql.startsWith("SELECT id FROM scheduling_task_instance WHERE chain_run_id="))return List.of();
                throw new AssertionError("Unexpected diagnostic query "+sql);});
            when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        }
        Optional<SchedulingDispatchDiagnostics.ControlAttempt> observe(){TransactionSynchronizationManager.setActualTransactionActive(true);try{return service.lockControl(instance,new SchedulingDispatchDiagnostics.ControlRun(70,19L,71,run.get("status").toString(),((Number)run.get("lock_version")).longValue(),((Number)run.get("control_state_revision")).longValue()));}finally{TransactionSynchronizationManager.clear();}}
        List<Object[]> updates(){return mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).map(org.mockito.invocation.Invocation::getArguments).toList();}
        static SchedulingAuthorizationFailure failure(){return new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED,"Rejected by current original policy");}
        static Map<String,Object> cleanup(String state,long revision){return Map.of("parent_run_id",70L,"tenant_id",19L,"parent_status","CANCELLED","child_run_id",201L,"state",state,"revision",revision,"ready",Set.of("READY","RETRY").contains(state));}
    }
}
