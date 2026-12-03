package com.tiny.platform.infrastructure.scheduling.service;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class HandlerReconciliationBoundaryTest {
 @Test void missingOriginalLeaseRecordsVisibleBlockWithoutReclaimingOrConsuming(){run(false);}
 @Test void temporaryReadFailureRecordsBoundedRetryWithoutChangingBusinessState(){run(true);}
 @Test @SuppressWarnings("unchecked") void validOriginalLeaseContinuesThroughReconciliationAndClearsRetryState(){validLease(false);}
 @Test void externalQueryFailureRetainsBusinessStateAndSchedulesRetry(){validLease(true);}
 @Test void expiredWorkerLeaseReclaimsInsteadOfPermanentlyBlocking(){validLease(false,true);}
 @Test @SuppressWarnings("unchecked") void callerTransactionCannotPublishDiagnosticsBeforeItsRollback(){
  var jdbc=mock(JdbcTemplate.class);var manager=mock(PlatformTransactionManager.class);
  var service=new HandlerExecutionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class),mock(ObjectProvider.class),mock(SchedulingTaskInstanceRepository.class),manager);
  org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
  try{assertThrows(IllegalStateException.class,service::reconcile);verifyNoInteractions(jdbc,manager);}
  finally{org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);}
 }
 @SuppressWarnings("unchecked") private void validLease(boolean queryFails){validLease(queryFails,false);}
 @SuppressWarnings("unchecked") private void validLease(boolean queryFails,boolean shortLeaseExpired){
  var jdbc=mock(JdbcTemplate.class);var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var row=new HashMap<String,Object>();row.put("instance_id",871L);row.put("attempt_no",1);row.put("tenant_id",null);row.put("handler_id","test");row.put("remote_id",null);row.put("execution_epoch",1L);row.put("reconcile_revision",0L);
  when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
  var instance=new SchedulingTaskInstance();instance.setId(871L);instance.setAttemptNo(1);instance.setTenantId(null);when(instances.findById(871L)).thenReturn(Optional.of(instance));
  var mapper=new ObjectMapper();var lease=new com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference(871,UUID.randomUUID(),"worker","worker-a",1,java.time.Instant.now().plusSeconds(shortLeaseExpired?-60:60),"a".repeat(64));
  when(jdbc.queryForList(anyString(),eq(String.class),any(),any(),any())).thenReturn(List.of(mapper.writeValueAsString(lease)));
  var workers=mock(ObjectProvider.class);var worker=mock(TaskWorkerService.class);when(workers.getObject()).thenReturn(worker);when(worker.getWorkerId()).thenReturn("worker-a");
  var queried=new java.util.concurrent.atomic.AtomicBoolean();var registries=mock(ObjectProvider.class);var registry=mock(TaskExecutorRegistry.class);when(registries.getObject()).thenReturn(registry);if(queryFails){var handler=mock(JobHandler.class);when(handler.allowedScopes()).thenReturn(Set.of("PLATFORM"));when(handler.capabilities()).thenReturn(new JobHandler.Capabilities(JobHandler.Mode.HTTP,JobHandler.ResultMode.POLL,true,false));try{when(handler.query(anyLong(),anyInt(),any(),any())).thenAnswer(call->{queried.set(true);throw new java.io.IOException("private remote details");});}catch(Exception impossible){throw new AssertionError(impossible);}when(registry.find("test")).thenReturn(Optional.of(new TaskExecutorRegistry.ManagedExecutor(handler)));when(jdbc.queryForObject(contains("SELECT phase"),eq(String.class),any(),any(),any())).thenReturn("RUNNING");}else when(registry.find("test")).thenReturn(Optional.empty());
  var service=new HandlerExecutionService(jdbc,mapper,registries,workers,instances,manager);ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
  service.reconcile();if(shortLeaseExpired){verify(authorization).claim(instance,"worker-a");verify(authorization,never()).checkpoint(any());}else{verify(authorization).checkpoint(instance);verify(authorization,never()).claim(any(),any());}
  if(queryFails){assertTrue(queried.get(),"Must exercise actual handler query, not an earlier fixture failure");var writes=mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).toList();assertTrue(writes.stream().anyMatch(i->i.getArguments().length>1&&"RETRY".equals(i.getArguments()[1])));assertFalse(writes.stream().anyMatch(i->((String)i.getArguments()[0]).contains("reconcile_state='READY'")));assertFalse(writes.stream().anyMatch(i->((String)i.getArguments()[0]).contains("consumed=TRUE")));}
  else verify(jdbc).update(contains("reconcile_state='READY'"),eq(871L),eq(1),isNull(),eq(1L),eq(0L));verify(manager,never()).rollback(any());
 }
 @Test void provenOriginalExpiryBlocksOnlyTheMatchingOriginalCapabilityAfterRollback(){
  var id=UUID.randomUUID();var now=java.time.Instant.now();
  recoveryFailure(new com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired(id,now.minusSeconds(1),now),id,true);
 }
 @Test void differentOriginalDelegationCannotBlockTheCurrentCapability(){
  var now=java.time.Instant.now();
  recoveryFailure(new com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired(UUID.randomUUID(),now,now),UUID.randomUUID(),false);
 }
 @Test void disabledTaskDenialAndExpiryTextDoNotBecomePermanentOriginalExpiry(){
  recoveryFailure(new org.springframework.security.access.AccessDeniedException("Native execution task disabled or missing"),UUID.randomUUID(),false);
  recoveryFailure(new IllegalStateException("Delegation expired"),UUID.randomUUID(),false);
 }
 @Test void handlerCannotAssertOriginalExpiryForThePlatform(){observationExpiry(true);}
 @Test void originalExpiryAtResultAuthorizationIsNotSwallowedAsATransportFailure(){observationExpiry(false);}
 @SuppressWarnings("unchecked") private void observationExpiry(boolean fromHandler){
  var jdbc=mock(JdbcTemplate.class);var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var row=new HashMap<String,Object>();row.put("instance_id",871L);row.put("attempt_no",1);row.put("tenant_id",null);row.put("handler_id","test");row.put("remote_id",null);row.put("execution_epoch",1L);row.put("reconcile_revision",0L);
  when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
  var instance=new SchedulingTaskInstance();instance.setId(871L);instance.setAttemptNo(1);instance.setTenantId(null);instance.setStatus("RUNNING");when(instances.findById(871L)).thenReturn(Optional.of(instance));
  var mapper=new ObjectMapper();var delegation=UUID.randomUUID();var now=java.time.Instant.now();
  var lease=new com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference(871,delegation,"worker","worker-a",1,now.plusSeconds(60),"a".repeat(64));
  when(jdbc.queryForList(anyString(),eq(String.class),any(),any(),any())).thenReturn(List.of(mapper.writeValueAsString(lease)));
  var workers=mock(ObjectProvider.class);var worker=mock(TaskWorkerService.class);when(workers.getObject()).thenReturn(worker);when(worker.getWorkerId()).thenReturn("worker-a");
  var failure=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired(delegation,now,now);
  var checks=new java.util.concurrent.atomic.AtomicInteger();doAnswer(call->{if(checks.incrementAndGet()==2&&!fromHandler)throw failure;return null;}).when(authorization).require(eq(instance),any());
  var registry=mock(TaskExecutorRegistry.class);var provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(registry);
  var handler=mock(JobHandler.class);when(handler.allowedScopes()).thenReturn(Set.of("PLATFORM"));when(handler.capabilities()).thenReturn(new JobHandler.Capabilities(JobHandler.Mode.HTTP,JobHandler.ResultMode.POLL,true,false));
  try{when(handler.query(anyLong(),anyInt(),any(),any())).thenAnswer(call->{if(fromHandler)throw failure;return new JobHandler.Observation(JobHandler.Phase.SUCCESS,"remote",Map.of("ok",true),null);});}catch(Exception impossible){throw new AssertionError(impossible);}
  when(registry.find("test")).thenReturn(Optional.of(new TaskExecutorRegistry.ManagedExecutor(handler)));
  when(jdbc.queryForObject(contains("SELECT phase"),eq(String.class),any(),any(),any())).thenReturn("RUNNING");
  var service=new HandlerExecutionService(jdbc,mapper,provider,workers,instances,manager);ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);service.reconcile();
  var writes=mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).toList();
  var diagnostic=writes.stream().filter(i->((String)i.getArguments()[0]).contains("reconcile_reason=?")).findFirst().orElseThrow().getArguments();
  assertEquals(fromHandler?"RETRY":"BLOCKED",diagnostic[1]);assertEquals(fromHandler?"RECONCILIATION_RETRY_REQUIRED":"ORIGINAL_DELEGATION_EXPIRED",diagnostic[2]);
  assertEquals(fromHandler?1:2,checks.get());
  assertFalse(writes.stream().anyMatch(i->((String)i.getArguments()[0]).contains("SET phase=")));assertFalse(writes.stream().anyMatch(i->((String)i.getArguments()[0]).contains("consumed=TRUE")));
  verify(worker,never()).completeHandler(any(),any(),any());assertEquals("RUNNING",instance.getStatus());
 }
 @SuppressWarnings("unchecked") private void recoveryFailure(RuntimeException failure,UUID currentDelegation,boolean matches){
  var jdbc=mock(JdbcTemplate.class);var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var row=new HashMap<String,Object>();row.put("instance_id",871L);row.put("attempt_no",2);row.put("tenant_id",19L);row.put("handler_id","test");row.put("remote_id",null);row.put("execution_epoch",3L);row.put("reconcile_revision",4L);
  when(jdbc.queryForList(anyString())).thenReturn(List.of(row));
  var instance=new SchedulingTaskInstance();instance.setId(871L);instance.setAttemptNo(2);instance.setTenantId(19L);instance.setStatus("RUNNING");
  when(instances.findById(871L)).thenReturn(Optional.of(instance));
  var mapper=new ObjectMapper();var lease=new com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference(871,currentDelegation,"worker","worker-a",7,java.time.Instant.now().plusSeconds(60),"a".repeat(64));
  when(jdbc.queryForList(anyString(),eq(String.class),any(),any(),any())).thenReturn(List.of(mapper.writeValueAsString(lease)));
  var workers=mock(ObjectProvider.class);var worker=mock(TaskWorkerService.class);when(workers.getObject()).thenReturn(worker);when(worker.getWorkerId()).thenReturn("worker-a");
  var registry=mock(ObjectProvider.class);doThrow(failure).when(authorization).checkpoint(instance);
  var service=new HandlerExecutionService(jdbc,mapper,registry,workers,instances,manager);ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
  service.reconcile();
  var writes=mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).toList();assertEquals(1,writes.size());
  var args=writes.getFirst().getArguments();String sql=(String)args[0];
  boolean expired=failure instanceof com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired;
  assertEquals(expired?"BLOCKED":"RETRY",args[1]);assertEquals(expired?"ORIGINAL_DELEGATION_EXPIRED":"RECONCILIATION_RETRY_REQUIRED",args[2]);
  assertEquals(871L,args[4]);assertEquals(2,args[5]);assertEquals(19L,args[6]);assertEquals(3L,args[7]);assertEquals(4L,args[8]);
  assertEquals(false,args[9],"Expiry must not reuse the missing-capability predicate");
  if(expired){
   var original=(com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired)failure;
   assertEquals(original.delegationId().toString(),args[10]);assertEquals(original.delegationId().toString(),args[11]);
   assertEquals(matches,currentDelegation.equals(original.delegationId()),"A stale failure's ID must be the CAS value, never substituted with the current capability");
  }else {assertNull(args[10]);assertNull(args[11]);}
  assertTrue(sql.contains("authorization_lease IS NOT NULL"));assertTrue(sql.contains("JSON_EXTRACT(authorization_lease,'$.delegationId')"));
  assertTrue(sql.contains("execution_epoch=? AND consumed=FALSE"));assertTrue(sql.contains("reconcile_revision=? AND reconcile_state<>'BLOCKED'"));
  String changedColumns=sql.substring(0,sql.indexOf(" WHERE "));
  for(String forbidden:List.of("consumed=","phase=","execution_active=","result_json=","authorization_lease="))assertFalse(changedColumns.contains(forbidden));
  verify(instances,never()).save(any());verify(authorization,never()).claim(any(),any());verify(worker,never()).completeHandler(any(),any(),any());verifyNoInteractions(registry);
  assertEquals("RUNNING",instance.getStatus());
  var order=inOrder(manager,jdbc);order.verify(manager).rollback(any());order.verify(jdbc).update(anyString(),any(Object[].class));
 }
 @Test @SuppressWarnings("unchecked") void unsupportedHandlerStillExposesTechnicalBlockWithoutActions(){
  var jdbc=mock(JdbcTemplate.class);when(jdbc.queryForObject(anyString(),eq(Long.class),any(),any())).thenReturn(1L);
  var row=Map.<String,Object>of("handler_id","missing","execution_epoch",1L,"attempt_no",1,"phase","UNKNOWN","local_exited",true,"reconcile_state","BLOCKED","reconcile_reason","MISSING_ORIGINAL_EXECUTION_CAPABILITY","reconcile_attempts",1);
  when(jdbc.queryForList(contains("SELECT h.*"),eq(871L),isNull())).thenReturn(List.of(row));
  var registry=mock(TaskExecutorRegistry.class);when(registry.find("missing")).thenReturn(Optional.empty());var provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(registry);
  var service=new HandlerControlService(jdbc,new ObjectMapper(),provider,mock(ObjectProvider.class),mock(PlatformTransactionManager.class));var result=service.status(871L,null);
  assertFalse(result.supported());assertTrue(result.allowedActions().isEmpty());assertEquals("BLOCKED",result.reconciliation().state());assertEquals("MISSING_ORIGINAL_EXECUTION_CAPABILITY",result.reconciliation().reason());
 }
 @SuppressWarnings("unchecked") private void run(boolean temporary){
  var jdbc=mock(JdbcTemplate.class);var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var row=new HashMap<String,Object>();row.put("instance_id",871L);row.put("attempt_no",1);row.put("tenant_id",null);row.put("handler_id","test");row.put("remote_id",null);row.put("execution_epoch",1L);row.put("reconcile_revision",0L);
  when(jdbc.queryForList(anyString())).thenAnswer(call->{String sql=call.getArgument(0);assertTrue(sql.contains("reconcile_state<>'BLOCKED'"));assertTrue(sql.contains("reconcile_next_at<=NOW(6)"));return List.of(row);});
  var instance=new SchedulingTaskInstance();instance.setId(871L);instance.setAttemptNo(1);instance.setTenantId(null);instance.setStatus("FAILED");
  if(temporary)when(instances.findById(871L)).thenThrow(new org.springframework.dao.TransientDataAccessResourceException("temporary"));else when(instances.findById(871L)).thenReturn(Optional.of(instance));
  when(jdbc.queryForList(anyString(),eq(String.class),any(),any(),any())).thenReturn(Collections.singletonList(null));
  var service=new HandlerExecutionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class),mock(ObjectProvider.class),instances,manager);
  ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
  service.reconcile();
  verifyNoInteractions(authorization);verify(instances,never()).save(any());assertEquals("FAILED",instance.getStatus());
  var updates=mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).toList();assertEquals(1,updates.size());
  Object[] args=updates.getFirst().getArguments();String sql=(String)args[0];assertEquals(temporary?"RETRY":"BLOCKED",args[1]);assertEquals(temporary?"RECONCILIATION_RETRY_REQUIRED":"MISSING_ORIGINAL_EXECUTION_CAPABILITY",args[2]);
  assertTrue(sql.contains("execution_epoch=? AND consumed=FALSE"));assertTrue(sql.contains("reconcile_revision=? AND reconcile_state<>'BLOCKED'"));assertTrue(sql.contains("LEAST(300,POW(2,"));assertTrue(sql.contains("(?=FALSE OR authorization_lease IS NULL)"));assertFalse(sql.contains("SET consumed"));assertFalse(sql.substring(0,sql.indexOf(" WHERE ")).contains("authorization_lease="));
  verify(manager).rollback(any());
 }
 @Test @SuppressWarnings("unchecked") void discardedResultRejectsOldCallbackBeforeReusingOriginalAuthority()throws Exception{
  var jdbc=mock(JdbcTemplate.class);var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var service=new HandlerExecutionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class),mock(ObjectProvider.class),instances,manager);ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
  String token="dedicated-test-callback";String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  when(jdbc.queryForList(contains("callback_hash"),eq(String.class),eq(916L),eq(1),isNull())).thenReturn(List.of(hash));
  when(jdbc.queryForList(contains("SELECT execution_epoch"),eq(Long.class),eq(916L),eq(1),isNull())).thenReturn(List.of(2L));
  when(jdbc.queryForList(contains("FROM scheduling_handler_result_disposition"),eq(916L),eq(1),isNull(),eq(2L),eq(0L))).thenReturn(List.of(Map.of("control_id",77L)));
  assertFalse(service.callback(916L,1,null,token,new JobHandler.Observation(JobHandler.Phase.SUCCESS,"original",Map.of("ok",true),null)));
  verifyNoInteractions(instances,authorization);assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(call->call.getMethod().getName().equals("update")));
 }
 @Test @SuppressWarnings("unchecked") void staleReconciliationCannotReclaimOrConsumeADiscardedResult(){
  var jdbc=mock(JdbcTemplate.class);var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
  var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);
  var service=new HandlerExecutionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class),mock(ObjectProvider.class),instances,manager);ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);
  var row=new HashMap<String,Object>();row.put("instance_id",916L);row.put("attempt_no",1);row.put("tenant_id",null);row.put("execution_epoch",2L);row.put("reconcile_revision",3L);
  when(jdbc.queryForList(anyString())).thenAnswer(call->{assertTrue(((String)call.getArgument(0)).contains("NOT EXISTS(SELECT 1 FROM scheduling_handler_result_disposition"));return List.of(row);});
  when(jdbc.queryForList(contains("SELECT execution_epoch"),eq(Long.class),eq(916L),eq(1),isNull())).thenReturn(List.of(2L));
  when(jdbc.queryForList(contains("FROM scheduling_handler_result_disposition"),eq(916L),eq(1),isNull(),eq(2L),eq(0L))).thenReturn(List.of(Map.of("control_id",77L)));
  service.reconcile();verifyNoInteractions(instances,authorization);verify(manager).rollback(any());
  var writes=mockingDetails(jdbc).getInvocations().stream().filter(call->call.getMethod().getName().equals("update")).toList();assertEquals(1,writes.size());String diagnostic=(String)writes.getFirst().getArguments()[0];assertTrue(diagnostic.contains("reconcile_state<>'BLOCKED'"));assertTrue(diagnostic.contains("reconcile_revision=?"));assertFalse(diagnostic.contains("consumed=TRUE"));
 }
 @Test @SuppressWarnings("unchecked") void callbackJoiningOlderSnapshotUsesCurrentExactScopeReceiptBeforeAcceptingResult()throws Exception{
  for(Long tenant:Arrays.asList(null,19L)){
   var jdbc=mock(JdbcTemplate.class);var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
   var instances=mock(SchedulingTaskInstanceRepository.class);var authorization=mock(SchedulingInstanceAuthorization.class);var logs=mock(SchedulingExecutionLogStore.class);
   var service=new HandlerExecutionService(jdbc,new ObjectMapper(),mock(ObjectProvider.class),mock(ObjectProvider.class),instances,manager);
   ReflectionTestUtils.setField(service,"instanceAuthorization",authorization);ReflectionTestUtils.setField(service,"executionLogs",logs);
   String token="older-snapshot-test";String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
   when(jdbc.queryForList(contains("callback_hash"),eq(String.class),eq(916L),eq(1),eq(tenant))).thenReturn(List.of(hash));
   when(jdbc.queryForList(contains("SELECT execution_epoch"),eq(Long.class),eq(916L),eq(1),eq(tenant))).thenReturn(List.of(2L));
   // Simulate an old RR snapshot without the receipt and a current read after its commit.
   when(jdbc.queryForList(contains("FROM scheduling_handler_result_disposition"),any(Object[].class))).thenAnswer(call->{
    String sql=call.getArgument(0);return sql.endsWith("FOR SHARE")?List.of(Map.of("control_id",77L)):List.of();
   });
   org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
   try{assertFalse(service.callback(916L,1,tenant,token,new JobHandler.Observation(JobHandler.Phase.SUCCESS,"original",Map.of("ok",true),null)));}
   finally{org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);}
   var order=inOrder(jdbc);
   order.verify(jdbc).queryForList(contains("callback_hash"),eq(String.class),eq(916L),eq(1),eq(tenant));
   order.verify(jdbc).queryForList(contains("SELECT execution_epoch"),eq(Long.class),eq(916L),eq(1),eq(tenant));
   order.verify(jdbc).queryForList(argThat(sql->sql.contains("FORCE INDEX (uk_handler_result_disposition)")&&sql.contains("tenant_id <=> ?")&&sql.endsWith("scope_id=? FOR SHARE")),eq(916L),eq(1),eq(tenant),eq(2L),eq(tenant==null?0L:tenant));
   verifyNoInteractions(instances,authorization,logs);verify(jdbc,never()).update(anyString(),any(Object[].class));
  }
 }

}
