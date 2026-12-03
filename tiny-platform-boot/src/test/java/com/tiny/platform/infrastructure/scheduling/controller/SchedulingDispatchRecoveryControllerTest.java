package com.tiny.platform.infrastructure.scheduling.controller;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeCommands;
import com.tiny.platform.infrastructure.scheduling.repository.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real controller, SchedulingService recovery and production exception mapping. HTTP admission is tested separately. */
class SchedulingDispatchRecoveryControllerTest {
    private static final UUID ID=UUID.fromString("d1388ffd-22b2-4c51-adc6-8b89c5096b1c");
    @AfterEach void clear(){TenantContext.clear();TransactionSynchronizationManager.clear();}
    @ParameterizedTest @ValueSource(strings={"READY","BLOCKED"})
    void unavailableOriginalIsForbiddenThroughTheExistingNodeTriggerServiceEvenWhenTechnicallyReady(String state)throws Exception{
        var now=Instant.parse("2026-11-10T00:00:00Z");
        for(RuntimeException failure:List.of(new DelegationAuthority.OriginalDelegationExpired(ID,now,now),
                new DelegationAuthority.OriginalDelegationUnavailable(ID,DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND),
                new DelegationAuthority.OriginalDelegationUnavailable(ID,DelegationAuthority.OriginalDelegationUnavailable.Reason.BINDING_CHANGED))){
            exercise(state,DelegationAuthority.Stage.DISPATCH,failure,false);
        }
    }
    @Test void originalExpiryAtFinalRecoveryFenceRollsBackAndRemainsForbidden()throws Exception{
        var now=Instant.parse("2026-11-10T00:00:00Z");
        exercise("BLOCKED",DelegationAuthority.Stage.FINAL_COMMIT,new DelegationAuthority.OriginalDelegationExpired(ID,now,now),true);
    }
    private void exercise(String state,DelegationAuthority.Stage deniedStage,RuntimeException failure,boolean recoveryAttempted)throws Exception{
        TenantContext.setActiveTenantId(19L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(19L);
        var instances=mock(SchedulingTaskInstanceRepository.class);var chains=mock(SchedulingChainRepository.class);var versions=mock(SchedulingChainVersionRepository.class);
        var nodes=mock(SchedulingChainNodeRepository.class);var runs=mock(SchedulingChainRunRepository.class);
        // Boot uses the subclass mock maker globally. Restrict inline instrumentation to this final boundary mock.
        var auth=mock(SchedulingInstanceAuthorization.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var chain=new SchedulingChain();chain.setId(41L);chain.setTenantId(19L);when(chains.findByIdAndTenantId(41L,19L)).thenReturn(Optional.of(chain));
        var version=new SchedulingChainVersion();version.setId(51L);version.setChainId(41L);version.setTenantId(19L);when(versions.findByIdAndTenantId(51L,19L)).thenReturn(Optional.of(version));
        var node=new SchedulingChainNode();node.setId(61L);node.setChainVersionId(51L);node.setNodeCode("a");node.setNodeType("TASK");when(nodes.findById(61L)).thenReturn(Optional.of(node));
        var run=new SchedulingChainRun();run.setId(77L);run.setChainId(41L);run.setTenantId(19L);run.setStatus("RUNNING");when(runs.findByIdAndTenantId(77L,19L)).thenReturn(Optional.of(run));
        var instance=new SchedulingTaskInstance();instance.setId(871L);instance.setTenantId(19L);instance.setAttemptNo(2);instance.setChainRunId(77L);instance.setAuthorizationSubjectId(17L);instance.setAuthorizationDelegationId(ID.toString());
        when(instances.findTopByChainRunIdAndNodeCodeOrderByIdDesc(77L,"a")).thenReturn(Optional.of(instance));
        doThrow(failure).when(auth).authorize(instance,deniedStage);
        var sql=mock(JdbcTemplate.class);var diagnostics=new SchedulingDispatchDiagnostics(mock(DataSource.class),auth,mock(PlatformTransactionManager.class));ReflectionTestUtils.setField(diagnostics,"jdbc",sql);
        var row=new HashMap<String,Object>();row.put("attempt_no",2);row.put("command_revision",0L);row.put("authorization_subject_id",17L);row.put("authorization_delegation_id",ID.toString());row.put("dispatch_revision",4L);row.put("dispatch_state",state);row.put("input_fingerprint","a".repeat(64));row.put("dispatch_ready",state.equals("READY"));
        when(sql.queryForList(anyString(),eq(871L),eq(19L))).thenReturn(List.of(row));when(sql.update(anyString(),any(Object[].class))).thenReturn(1);
        var service=new SchedulingService(null,null,chains,versions,nodes,null,runs,instances,null,null,null,null,null,null,new ObjectMapper(),null);
        ReflectionTestUtils.setField(service,"instanceAuthorization",auth);ReflectionTestUtils.setField(service,"dispatchDiagnostics",diagnostics);
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call->{TransactionSynchronizationManager.setActualTransactionActive(true);return new SimpleTransactionStatus();});
        doAnswer(call->{TransactionSynchronizationManager.clear();return null;}).when(manager).rollback(any());
        var transaction=new TransactionTemplate(manager);
        var controlSource=controlDataSource();
        SchedulingRuntimeCommands commands=(operation,resource,runId,nodeId,input)->transaction.execute(status->{
            assertEquals("node-trigger",operation);
            var claim=new DelegationAuthority.Binding(17,"TENANT",19L,"scheduling:node:trigger","scheduling-execution","control-instance:871","0","a".repeat(64));
            try(var control=NativeControlTransition.begin(controlSource,List.of(claim),"node-trigger",871)){
                control.authorize(mock(DelegationAuthority.class),UUID.randomUUID(),"scheduling-worker","node-trigger",77);
                service.triggerNode(resource,runId,nodeId);throw new AssertionError("An invalid original must never complete the trigger");
            }
        });
        var mvc=MockMvcBuilders.standaloneSetup(new SchedulingRuntimeCommandController(commands))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler()).build();
        var result=mvc.perform(post("/scheduling/chain/41/run/77/node/61/trigger").contentType("application/json")
            .content("{\"commandId\":\"a303cf8b-a833-4d6d-bb1b-6198040009ab\",\"expectedRunRevision\":\"0\",\"instanceId\":\"871\",\"expectedInstanceRevision\":\"0\"}"))
            .andExpect(status().isForbidden()).andReturn();
        assertTrue(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("新派发命令"));verify(manager).rollback(any());verify(manager,never()).commit(any());
        verify(instances,never()).saveAndFlush(any());verify(auth,never()).submit(any(),any());verify(auth,never()).claim(any(),any());
        verify(sql,times(recoveryAttempted?1:0)).update(anyString(),any(Object[].class));
        assertEquals("PENDING",instance.getStatus());assertEquals(ID.toString(),instance.getAuthorizationDelegationId());
    }
    private static DataSource controlDataSource()throws Exception{
        var source=mock(DataSource.class);var connection=mock(java.sql.Connection.class);when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenAnswer(call->{
            String query=call.getArgument(0);assertTrue(query.contains("FROM scheduling_task_instance"));assertTrue(query.endsWith("FOR UPDATE"));
            var statement=mock(java.sql.PreparedStatement.class);var rows=mock(java.sql.ResultSet.class);var metadata=mock(java.sql.ResultSetMetaData.class);
            when(statement.executeQuery()).thenReturn(rows);when(rows.next()).thenReturn(true,false);when(rows.getMetaData()).thenReturn(metadata);
            when(metadata.getColumnCount()).thenReturn(2);when(metadata.getColumnLabel(1)).thenReturn("status");when(metadata.getColumnLabel(2)).thenReturn("revision");
            when(rows.getObject(1)).thenReturn("PENDING");when(rows.getObject(2)).thenReturn(0L);return statement;
        });
        return source;
    }
}
