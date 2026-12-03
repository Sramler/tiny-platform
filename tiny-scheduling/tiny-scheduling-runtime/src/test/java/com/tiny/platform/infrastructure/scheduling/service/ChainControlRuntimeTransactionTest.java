package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real transaction lifecycle; staged repository/child records and authorization boundaries are test doubles. No database. */
class ChainControlRuntimeTransactionTest {
    @AfterEach void clean(){assertFalse(TransactionSynchronizationManager.isActualTransactionActive());assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());}
    @Test void rejectedNodeRollsBackBeforeDiagnosisAndDoesNotStarveAnIndependentBranch()throws Exception{
        var f=new Fixture();f.add(1,"a","START");f.add(2,"b","START");f.denied.add(1L);
        f.runtime.advanceRun(70L);
        assertEquals("PENDING",f.nodes.get(1L).getStatus());assertEquals("SUCCESS",f.nodes.get(2L).getStatus());
        assertTrue(f.events.indexOf("rollback:1")<f.events.indexOf("diagnostic:1"));assertTrue(f.blocked.contains(1L));
        f.runtime.advanceRun(70L);verify(f.authority).authorize(argThat(i->i.getId()==1L),eq(DelegationAuthority.Stage.DISPATCH));
    }
    @Test void aChildCreationAndItsParentReferenceRollBackTogetherOnFinalOriginalRejection()throws Exception{
        var f=new Fixture();f.add(1,"sub","SUBCHAIN");f.failRelinquish=true;
        f.runtime.advanceRun(70L);
        assertTrue(f.children.isEmpty());assertNull(f.nodes.get(1L).getChildRunId());assertEquals("PENDING",f.nodes.get(1L).getStatus());
        assertTrue(f.events.contains("stage-child:201"));assertTrue(f.events.contains("stage-node:1"));assertTrue(f.blocked.contains(1L));
        verify(f.scheduling).startChildRun(any(),eq(80L));
    }
    @Test void joinRecomputesCurrentDependenciesUnderLocksInsteadOfUsingDiscoveryState()throws Exception{
        var f=new Fixture();f.add(1,"upstream","TASK").setStatus("SUCCESS");f.add(2,"join","JOIN");
        f.edges=List.of(Map.of("from_node_code","upstream","to_node_code","join"));f.currentDependencyStatus="RUNNING";
        f.runtime.advanceRun(70L);
        assertEquals("PENDING",f.nodes.get(2L).getStatus());verify(f.authority,never()).claim(any(),anyString());
        assertTrue(f.queries.stream().anyMatch(q->q.contains("node_code IN")&&q.endsWith("FOR SHARE")));
    }
    @Test void runningSubchainPollRetainsItsChildAndDoesNotStartAnotherExecution()throws Exception{
        var f=new Fixture();var node=f.add(1,"sub","SUBCHAIN");node.setStatus("RUNNING");node.setChildRunId(201L);
        f.runtime.advanceRun(70L);
        assertEquals(201L,f.nodes.get(1L).getChildRunId());assertEquals("RUNNING",f.nodes.get(1L).getStatus());
        verify(f.scheduling,never()).startChildRun(any(),any());verify(f.authority).relinquish(any());assertTrue(f.blocked.isEmpty());
    }
    @Test void uncommittedOuterSubmissionDefersAllControlWorkAndRollbackRunsNothing()throws Exception{
        var f=new Fixture();f.add(1,"a","START");
        f.outer.executeWithoutResult(status->{f.runtime.advanceRun(70L);assertTrue(f.queries.isEmpty());status.setRollbackOnly();});
        verifyNoInteractions(f.authority,f.instances);assertEquals(List.of("rollback:1"),f.events);
    }
    @Test void committedOuterSubmissionAdvancesOnlyAfterCommitWithoutRecursiveSynchronization()throws Exception{
        var f=new Fixture();f.add(1,"a","START");
        f.outer.executeWithoutResult(status->{f.runtime.advanceRun(70L);assertTrue(f.queries.isEmpty());});
        assertEquals("commit:1",f.events.getFirst());assertEquals("SUCCESS",f.nodes.get(1L).getStatus());
    }
    @Test void scanningUsesAStableCursorAndDoesNotKeepSelectingTheFirstPage()throws Exception{
        var f=new Fixture();when(f.jdbc.queryForList(contains("SELECT DISTINCT i.chain_run_id"),eq(Long.class),any(Object[].class)))
            .thenReturn(List.of(70L),List.of(170L),List.of(),List.of(70L));
        f.runtime.tick();f.runtime.tick();f.runtime.tick();
        var calls=mockingDetails(f.jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("queryForList")&&i.getArgument(0).toString().contains("SELECT DISTINCT i.chain_run_id")).toList();
        assertEquals(List.of(0L,70L,170L,0L),calls.stream().map(i->i.getArgument(2)).toList());
        assertTrue(calls.getFirst().getArgument(0).toString().contains("d.parent_state_revision=r.control_state_revision"));
    }
    @Test void pauseBarrierUsesTheLockedCurrentRunStateEvenIfDiscoverySawAnOlderTerminalState()throws Exception{
        var f=new Fixture();f.add(1,"a","START");var barrier=mock(ChainRunControlService.class);
        when(barrier.lockAndAllowDispatch(70L,19L)).thenReturn(false);ReflectionTestUtils.setField(f.runtime,"runControl",barrier);
        f.runtime.advanceRun(70L);
        verify(barrier).lockAndAllowDispatch(70L,19L);verifyNoInteractions(f.authority);assertEquals("PENDING",f.nodes.get(1L).getStatus());
        assertTrue(f.queries.stream().anyMatch(q->q.contains("control_state_revision")&&q.endsWith("FOR UPDATE")));
    }
    @Test void settledCancelledNodeCompletesOnlyItsExistingCleanupDiagnosticWithoutRewritingItsBusinessTerminal()throws Exception{
        var f=new Fixture();var node=f.add(1,"sub","SUBCHAIN");node.setStatus("CANCELLED");node.setChildRunId(201L);node.setResult("{\"retained\":true}");f.runStatus="CANCELLED";f.blocked.add(1L);
        when(f.diagnostics.childPending(201L,19L)).thenReturn(false);
        f.runtime.advanceRun(70L);
        verify(f.diagnostics).completedCleanup(any());verify(f.authority,never()).claim(any(),anyString());verify(f.authority,never()).complete(any(),any());
        verify(f.instances,never()).saveAndFlush(any());verify(f.instances,never()).save(any());assertEquals("{\"retained\":true}",f.nodes.get(1L).getResult());assertTrue(f.blocked.contains(1L));
    }
    @Test void cancellationOfAnUnstartedChildGraphConvergesWithoutExecutingItsControls()throws Exception{
        var f=new Fixture();var parent=f.add(1,"sub","SUBCHAIN");parent.setStatus("RUNNING");parent.setChildRunId(201L);f.runStatus="FAILED";
        f.addChild(301,"start","START");f.addChild(302,"end","END");f.addChild(303,"nested","SUBCHAIN");var old=f.addChild(304,"old","JOIN");old.setStatus("SUCCESS");old.setResult("{\"retained\":true}");
        f.runtime.advanceRun(70L);
        assertEquals("CANCELLED",f.childStatus);for(long id:List.of(301L,302L,303L)){assertEquals("CANCELLED",f.childControls.get(id).getStatus());verify(f.authority).authorize(argThat(i->i.getId()==id),eq(DelegationAuthority.Stage.FINAL_COMMIT));}
        assertEquals("SUCCESS",f.childControls.get(304L).getStatus());assertEquals("{\"retained\":true}",f.childControls.get(304L).getResult());
        verify(f.authority,never()).claim(argThat(i->i.getChainRunId()==201L),anyString());verify(f.diagnostics).completedCleanup(any());assertTrue(f.blocked.isEmpty());
        assertTrue(f.queries.stream().anyMatch(sql->sql.startsWith("SELECT i.id")&&sql.contains("NOT EXISTS")&&sql.endsWith("ORDER BY i.id FOR UPDATE")));
    }
    @Test void oneChildOriginalRejectionRollsBackTheEntireCancellationAndBlocksOnlyTheParentCleanup()throws Exception{
        var f=new Fixture();var parent=f.add(1,"sub","SUBCHAIN");parent.setStatus("RUNNING");parent.setChildRunId(201L);f.runStatus="FAILED";
        f.addChild(301,"start","START");f.addChild(302,"end","END");f.denied.add(302L);
        f.runtime.advanceRun(70L);
        assertEquals("RUNNING",f.childStatus);assertEquals("RUNNING",f.nodes.get(1L).getStatus());assertTrue(f.childControls.values().stream().allMatch(i->"PENDING".equals(i.getStatus())));
        verify(f.diagnostics,never()).completedCleanup(any());verify(f.authority,never()).invalidateExecutionLease(any());assertEquals(Set.of(1L),f.blocked);
        var failure=mockingDetails(f.diagnostics).getInvocations().stream().filter(i->i.getMethod().getName().equals("failedControl")).findFirst().orElseThrow().<SchedulingAuthorizationFailure>getArgument(1);
        assertEquals(SchedulingAuthorizationFailure.Reason.CHILD_EXECUTION_AUTHORITY_REJECTED,failure.reason());
    }
    @Test void finalParentRejectionRollsBackAlreadyStagedChildControlsAndChildRunCancellation()throws Exception{
        var f=new Fixture();var parent=f.add(1,"sub","SUBCHAIN");parent.setStatus("RUNNING");parent.setChildRunId(201L);f.runStatus="FAILED";f.failComplete=true;
        f.addChild(301,"start","START");f.addChild(302,"end","END");
        f.runtime.advanceRun(70L);
        assertTrue(f.events.contains("stage-node:301"));assertTrue(f.events.contains("stage-node:302"));
        assertEquals("RUNNING",f.childStatus);assertEquals("RUNNING",f.nodes.get(1L).getStatus());assertTrue(f.childControls.values().stream().allMatch(i->"PENDING".equals(i.getStatus())));
        assertEquals(Set.of(1L),f.blocked);verify(f.diagnostics,never()).completedCleanup(any());
    }
    static final class Fixture {
        final DataSource source=mock(DataSource.class);final JdbcTemplate jdbc=mock(JdbcTemplate.class);
        final SchedulingTaskInstanceRepository instances=mock(SchedulingTaskInstanceRepository.class);
        final SchedulingInstanceAuthorization authority=mock(SchedulingInstanceAuthorization.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        final SchedulingDispatchDiagnostics diagnostics=mock(SchedulingDispatchDiagnostics.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        final SchedulingService scheduling=mock(SchedulingService.class);
        final Map<Long,SchedulingTaskInstance> nodes=new TreeMap<>(),childControls=new TreeMap<>();final Set<Long> denied=new HashSet<>(),blocked=new HashSet<>(),children=new HashSet<>();
        final Map<Connection,Map<Long,SchedulingTaskInstance>> stagedNodes=new IdentityHashMap<>();final Set<Connection> cancellingChild=Collections.newSetFromMap(new IdentityHashMap<>());
        final List<String> events=new ArrayList<>(),queries=new ArrayList<>();final Map<Connection,List<Runnable>> pending=new IdentityHashMap<>();
        final ChainControlRuntime runtime;final TransactionTemplate outer,diagnosticTx;
        List<Map<String,Object>> edges=List.of();String currentDependencyStatus="SUCCESS",runStatus="RUNNING",childStatus="RUNNING";boolean failRelinquish,failComplete;
        Fixture()throws Exception{
            var sequence=new java.util.concurrent.atomic.AtomicInteger();
            when(source.getConnection()).thenAnswer(call->{int id=sequence.incrementAndGet();var connection=mock(Connection.class);when(connection.getAutoCommit()).thenReturn(true);pending.put(connection,new ArrayList<>());
                doAnswer(c->{pending.get(connection).forEach(Runnable::run);events.add("commit:"+id);return null;}).when(connection).commit();
                doAnswer(c->{pending.get(connection).clear();events.add("rollback:"+id);return null;}).when(connection).rollback();
                when(connection.prepareStatement(anyString())).thenThrow(new AssertionError("No database SQL permitted"));return connection;});
            var manager=new DataSourceTransactionManager(source);outer=new TransactionTemplate(manager);diagnosticTx=new TransactionTemplate(manager);
            diagnosticTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            var callback=new SchedulingDispatchDiagnostics(source,authority,manager);
            doAnswer(call->{callback.afterCommit(call.getArgument(0));return null;}).when(diagnostics).afterCommit(any());
            when(diagnostics.lockControl(any(),any())).thenAnswer(call->{SchedulingTaskInstance i=call.getArgument(0);SchedulingDispatchDiagnostics.ControlRun r=call.getArgument(1);
                var base=new SchedulingDispatchDiagnostics.Attempt(i.getId(),19L,1,"0",17L,i.getAuthorizationDelegationId(),"a".repeat(64),0,"READY",null,true);
                boolean cleanup=!"RUNNING".equals(r.status())&&"SUBCHAIN".equals(i.getNodeType())&&i.getChildRunId()!=null;
                return Optional.of(new SchedulingDispatchDiagnostics.ControlAttempt(base,r,i.getNodeCode(),i.getNodeType(),i.getStatus(),i.getChildRunId(),false,"ABSENT",cleanup,0,cleanup||!blocked.contains(i.getId())));});
            when(diagnostics.failedControl(any(),any())).thenAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());SchedulingDispatchDiagnostics.ControlAttempt a=call.getArgument(0);
                return diagnosticTx.execute(status->{events.add("diagnostic:"+a.original().instanceId());stage(()->blocked.add(a.original().instanceId()));return 1;});});
            when(instances.findByChainRunId(anyLong())).thenAnswer(call->nodes.values().stream().map(Fixture::copy).toList());
            when(instances.findById(anyLong())).thenAnswer(call->{Long id=call.getArgument(0);return Optional.ofNullable(nodes.containsKey(id)?nodes.get(id):childControls.get(id)).map(Fixture::copy);});
            when(instances.saveAndFlush(any())).thenAnswer(call->save(call.getArgument(0)));
            when(instances.save(any())).thenAnswer(call->save(call.getArgument(0)));
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);queries.add(sql);
                if(sql.startsWith("SELECT tenant_id"))return List.of(Map.of("tenant_id",19L));
                if(sql.startsWith("SELECT status,tenant_id")){assertTrue(TransactionSynchronizationManager.isActualTransactionActive());return List.of(Map.of("status",runStatus,"tenant_id",19L,"chain_version_id",71L,"lock_version",2L,"control_state_revision",1L));}
                if(sql.startsWith("SELECT from_node_code,to_node_code"))return edges;
                if(sql.startsWith("SELECT id,node_code"))return List.of(Map.of("id",1L,"node_code","upstream","node_type","TASK","status",currentDependencyStatus,"execution_active",false,"attempt_no",1,"result","{}"));
                if(sql.startsWith("SELECT status FROM scheduling_chain_run"))return List.of(Map.of("status",cancellingChild.contains(connection())?"CANCELLED":childStatus));
                if(sql.startsWith("SELECT node_code,status"))return childControls.values().stream().map(i->{var current=stagedNodes.getOrDefault(connection(),Map.of()).getOrDefault(i.getId(),i);return Map.<String,Object>of("node_code",current.getNodeCode(),"status",current.getStatus(),"execution_active",current.isExecutionActive(),"result",Objects.toString(current.getResult(),"{}"));}).toList();
                if(sql.startsWith("SELECT id FROM"))return List.of(Map.of("id",1L));
                throw new AssertionError("Unexpected control query: "+sql);});
            when(jdbc.queryForList(anyString(),eq(String.class),any(Object[].class))).thenAnswer(call->edges.isEmpty()?List.of():List.of("upstream"));
            when(jdbc.queryForList(startsWith("SELECT i.id"),eq(Long.class),any(Object[].class))).thenAnswer(call->{queries.add(call.getArgument(0));return childControls.values().stream().filter(i->"PENDING".equals(i.getStatus())&&!i.isExecutionActive()&&i.getChildRunId()==null).map(SchedulingTaskInstance::getId).toList();});
            when(jdbc.queryForObject(anyString(),eq(Integer.class),any(Object[].class))).thenReturn(1);
            when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());if(call.<String>getArgument(0).startsWith("UPDATE scheduling_chain_run SET status='CANCELLED'")){cancellingChild.add(connection());stage(()->childStatus="CANCELLED");}return 1;});
            doAnswer(call->{SchedulingTaskInstance i=call.getArgument(0);if(denied.contains(i.getId()))throw failure();return null;}).when(authority).authorize(any(),any());
            doAnswer(call->{call.<Runnable>getArgument(1).run();if(failComplete)throw failure();return null;}).when(authority).complete(any(),any());
            doAnswer(call->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());if(failRelinquish)throw failure();return null;}).when(authority).relinquish(any());
            when(scheduling.startChildRun(any(),eq(80L))).thenAnswer(call->{assertTrue(TransactionSynchronizationManager.isActualTransactionActive());stage(()->children.add(201L));events.add("stage-child:201");var child=new SchedulingChainRun();child.setId(201L);return child;});
            @SuppressWarnings("unchecked") ObjectProvider<SchedulingService> services=mock(ObjectProvider.class);when(services.getObject()).thenReturn(scheduling);
            @SuppressWarnings("unchecked") ObjectProvider<TaskWorkerService> workers=mock(ObjectProvider.class);var worker=mock(TaskWorkerService.class);when(worker.getWorkerId()).thenReturn("fixture-worker");when(workers.getObject()).thenReturn(worker);
            runtime=new ChainControlRuntime(jdbc,new ObjectMapper(),instances,services,manager,mock(SchedulingExecutionLogStore.class));
            ReflectionTestUtils.setField(runtime,"instanceAuthorization",authority);ReflectionTestUtils.setField(runtime,"diagnostics",diagnostics);ReflectionTestUtils.setField(runtime,"workers",workers);
        }
        SchedulingTaskInstance add(long id,String code,String type){var i=new SchedulingTaskInstance();i.setId(id);i.setTenantId(19L);i.setChainRunId(70L);i.setChainVersionId(71L);i.setNodeCode(code);i.setNodeType(type);i.setAuthorizationSubjectId(17L);i.setAuthorizationDelegationId("d1388ffd-22b2-4c51-adc6-8b89c5096b1c");i.setExecutionSnapshot("{\"childVersionId\":80,\"timeoutSec\":0}");i.setUpdatedAt(LocalDateTime.of(2026,1,1,0,0));nodes.put(id,i);return i;}
        SchedulingTaskInstance addChild(long id,String code,String type){var child=add(id,code,type);nodes.remove(id);child.setChainRunId(201L);childControls.put(id,child);return child;}
        SchedulingTaskInstance save(SchedulingTaskInstance i){var held=copy(i);stagedNodes.computeIfAbsent(connection(),ignored->new HashMap<>()).put(i.getId(),held);stage(()->(held.getChainRunId()==201L?childControls:nodes).put(held.getId(),held));events.add("stage-node:"+i.getId());return i;}
        Connection connection(){var holder=(ConnectionHolder)TransactionSynchronizationManager.getResource(source);assertNotNull(holder);return holder.getConnection();}
        void stage(Runnable action){assertTrue(TransactionSynchronizationManager.isActualTransactionActive());var holder=(ConnectionHolder)TransactionSynchronizationManager.getResource(source);assertNotNull(holder);pending.get(holder.getConnection()).add(action);}
        static SchedulingAuthorizationFailure failure(){return new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED,"Original policy rejected");}
        static SchedulingTaskInstance copy(SchedulingTaskInstance i){var x=new SchedulingTaskInstance();x.setId(i.getId());x.setTenantId(i.getTenantId());x.setChainRunId(i.getChainRunId());x.setChainVersionId(i.getChainVersionId());x.setNodeCode(i.getNodeCode());x.setNodeType(i.getNodeType());x.setStatus(i.getStatus());x.setChildRunId(i.getChildRunId());x.setAuthorizationSubjectId(i.getAuthorizationSubjectId());x.setAuthorizationDelegationId(i.getAuthorizationDelegationId());x.setExecutionSnapshot(i.getExecutionSnapshot());x.setUpdatedAt(i.getUpdatedAt());x.setResult(i.getResult());return x;}
    }
}
