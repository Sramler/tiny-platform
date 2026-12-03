package com.tiny.platform.infrastructure.export.demo;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoGenerationLifecycleDispatchTest {
 @Test void cleanupGetsFirstAvailableSlotOnTheNextPollUnderContinuousDispatch() {
  UUID dispatchId=UUID.randomUUID(), cleanupId=UUID.randomUUID();
  var dispatchRow=Map.<String,Object>of("id",dispatchId.toString(),"status","PENDING");
  var cleanupRow=Map.<String,Object>of("id",cleanupId.toString(),"status","PENDING");
  var worker=mock(JdbcNativeDemoGenerationWorker.class);
  var technical=mock(JdbcNativeDemoGenerationCleanup.class);
  var diagnostics=mock(NativeDemoDispatchDiagnostics.class);
  var queue=new ArrayDeque<Runnable>();
  java.util.concurrent.Executor executor=command->{
   if(!queue.isEmpty())throw new java.util.concurrent.RejectedExecutionException();
   queue.add(command);
  };
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(!call.getMethod().getName().equals("queryForList"))return RETURNS_DEFAULTS.answer(call);
   return call.<String>getArgument(0).contains(NativeDemoDispatchDiagnostics.cleanupCandidate())
     ? List.of(cleanupRow) : List.of(dispatchRow);
  }))) {
   var lifecycle=new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,executor,Clock.systemUTC(),ZoneOffset.UTC,diagnostics);
   lifecycle.poll();
   queue.remove().run();
   lifecycle.poll();
   queue.remove().run();
   verify(worker).execute(dispatchId,technical,diagnostics);
   verify(diagnostics).attemptCleanup(eq(cleanupId),eq(Set.of("PENDING")),isNull(),eq(0L),any());
   assertTrue(queue.isEmpty());
  }
 }
 @Test void acceptedPendingTasksDoNotHideLaterTasksFromTheNextScan() {
  var rows=new ArrayList<Map<String,Object>>();
  for(int i=0;i<20;i++) rows.add(Map.of("id",UUID.randomUUID().toString(),"status","PENDING"));
  var queue=new ArrayDeque<Runnable>();
  var worker=mock(JdbcNativeDemoGenerationWorker.class);
  var technical=mock(JdbcNativeDemoGenerationCleanup.class);
  var diagnostics=mock(NativeDemoDispatchDiagnostics.class);
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(!call.getMethod().getName().equals("queryForList"))return RETURNS_DEFAULTS.answer(call);
   String query=call.getArgument(0);
   if(query.contains(NativeDemoDispatchDiagnostics.cleanupCandidate()))return List.of();
   int limit=query.endsWith("LIMIT 8")?8:call.getArgument(call.getArguments().length-1);
   return rows.subList(0,Math.min(rows.size(),limit));
  }))){
   var lifecycle=new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,queue::add,Clock.systemUTC(),ZoneOffset.UTC,diagnostics);
   lifecycle.poll();
   assertEquals(8,queue.size());
   lifecycle.poll();
   assertEquals(16,queue.size());
   queue.forEach(Runnable::run);
   for(var row:rows.subList(0,16)){
    verify(worker).execute(UUID.fromString((String)row.get("id")),technical,diagnostics);
   }
   verifyNoMoreInteractions(worker);
  }
 }
 @Test void rejectedClaimIsRecordedAfterRollbackAndExcludedFromLaterScan() {
  UUID id=UUID.randomUUID();var row=new HashMap<String,Object>();row.put("id",id.toString());row.put("status","PENDING");row.put("lease_token",0L);
  var worker=mock(JdbcNativeDemoGenerationWorker.class);var technical=mock(JdbcNativeDemoGenerationCleanup.class);var diagnostic=mock(NativeDemoDispatchDiagnostics.class);
  var failure=new AccessDeniedException("original source revoked");doAnswer(call->{diagnostic.failed(row,failure);throw failure;}).when(worker).execute(id,technical,diagnostic);
  boolean[] blocked={false};when(diagnostic.failed(row,failure)).thenAnswer(call->{blocked[0]=true;return 1;});
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getMethod().getName().equals("queryForList")) {String query=(String)call.getArgument(0);if(query.contains(NativeDemoDispatchDiagnostics.cleanupCandidate()))return List.of();assertTrue(query.contains(NativeDemoDispatchDiagnostics.candidate()));return blocked[0]?List.of():List.of(row);}
   return RETURNS_DEFAULTS.answer(call);
  }))) {
   var lifecycle=new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,Runnable::run,Clock.systemUTC(),ZoneOffset.UTC,diagnostic);
   lifecycle.poll();lifecycle.poll();
   verify(worker,times(1)).execute(id,technical,diagnostic);verify(diagnostic,times(1)).failed(row,failure);
   verify(technical,never()).cleanup(any(),any(),anyLong());assertEquals("PENDING",row.get("status"));
  }
 }
 @Test void cleanupRejectionNeverPretendsPhysicalRowsWereRemoved() {
  UUID id=UUID.randomUUID(),owner=UUID.randomUUID();var row=Map.<String,Object>of("id",id.toString(),"status","FAILED","lease_token",2L,"lease_owner",owner.toString());
  var worker=mock(JdbcNativeDemoGenerationWorker.class);var technical=mock(JdbcNativeDemoGenerationCleanup.class);var diagnostic=mock(NativeDemoDispatchDiagnostics.class);
  var failure=new AccessDeniedException("cleanup source revoked");doThrow(failure).when(technical).cleanup(id,owner,2);when(diagnostic.attemptCleanup(eq(id),anySet(),eq(owner),eq(2L),any())).thenAnswer(call->{try{return ((java.util.function.Supplier<?>)call.getArgument(4)).get();}catch(RuntimeException error){diagnostic.failedCleanup(row,error);throw error;}});
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->call.getMethod().getName().equals("queryForList")?(((String)call.getArgument(0)).contains(NativeDemoDispatchDiagnostics.cleanupCandidate())?List.of(row):List.of()):RETURNS_DEFAULTS.answer(call)))) {
   new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,Runnable::run,Clock.systemUTC(),ZoneOffset.UTC,diagnostic).poll();
   verify(diagnostic).failedCleanup(row,failure);verify(worker,never()).execute(any(),any(),any());verify(technical,never()).expire(any());
  }
 }
 @Test void blockedBusinessDoesNotPreventIndependentlyAuthorizedExpiredLeaseTermination() {
  UUID id=UUID.randomUUID(),owner=UUID.randomUUID();
  var row=Map.<String,Object>of("id",id.toString(),"status","RUNNING","lease_token",2L,"lease_owner",owner.toString(),"dispatch_state","BLOCKED");
  var worker=mock(JdbcNativeDemoGenerationWorker.class);var technical=mock(JdbcNativeDemoGenerationCleanup.class);var diagnostic=mock(NativeDemoDispatchDiagnostics.class);
  when(diagnostic.attemptCleanup(eq(id),anySet(),eq(owner),eq(2L),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(4)).get());
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getMethod().getName().equals("queryForList")){
    String query=call.getArgument(0);
    if(query.contains(NativeDemoDispatchDiagnostics.cleanupCandidate())){assertTrue(query.contains("lease_until<=?"));return List.of(row);}
    return List.of();
   }return RETURNS_DEFAULTS.answer(call);
  }))){
   new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,Runnable::run,Clock.systemUTC(),ZoneOffset.UTC,diagnostic).poll();
   var order=inOrder(technical);order.verify(technical).failExpiredLease(id,owner,2);order.verify(technical).cleanup(id,owner,2);
   verifyNoInteractions(worker);verify(diagnostic,never()).attempt(any(),anySet(),any(),anyLong(),any());
  }
 }
 @Test void deniedTechnicalTerminationDoesNotFallThroughToDataDeletion() {
  UUID id=UUID.randomUUID(),owner=UUID.randomUUID();
  var row=Map.<String,Object>of("id",id.toString(),"status","RUNNING","lease_token",2L,"lease_owner",owner.toString());
  var worker=mock(JdbcNativeDemoGenerationWorker.class);var technical=mock(JdbcNativeDemoGenerationCleanup.class);var diagnostic=mock(NativeDemoDispatchDiagnostics.class);
  doThrow(new AccessDeniedException("no independent fail grant")).when(technical).failExpiredLease(id,owner,2);
  when(diagnostic.attemptCleanup(eq(id),anySet(),eq(owner),eq(2L),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(4)).get());
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->call.getMethod().getName().equals("queryForList")?(((String)call.getArgument(0)).contains(NativeDemoDispatchDiagnostics.cleanupCandidate())?List.of(row):List.of()):RETURNS_DEFAULTS.answer(call)))){
   new NativeDemoGenerationLifecycle(mock(DataSource.class),worker,technical,Runnable::run,Clock.systemUTC(),ZoneOffset.UTC,diagnostic).poll();
   verify(technical).failExpiredLease(id,owner,2);verify(technical,never()).cleanup(any(),any(),anyLong());verifyNoInteractions(worker);
  }
 }
}
