package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoDispatchDiagnosticsTest {
 @Test void cleanupUsesIndependentGateWithoutReenablingBlockedBusinessExecution() {
  var row=new HashMap<String,Object>();row.put("status","FAILED");row.put("lease_token",2L);UUID owner=UUID.randomUUID();row.put("lease_owner",owner.toString());row.put("dispatch_state","BLOCKED");row.put("cleanup_state","READY");
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->call.getMethod().getName().equals("queryForList")?List.of(row):RETURNS_DEFAULTS.answer(call)))) {
   var diagnostic=new NativeDemoDispatchDiagnostics(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),Clock.systemUTC(),ZoneOffset.UTC);
   assertEquals("cleaned",diagnostic.attemptCleanup(UUID.randomUUID(),Set.of("FAILED"),owner,2,()->"cleaned"));
   assertThrows(AccessDeniedException.class,()->diagnostic.attempt(UUID.randomUUID(),Set.of("FAILED"),owner,2,()->{fail("Business remains blocked");return null;}));
   row.put("cleanup_state","BLOCKED");
   assertThrows(AccessDeniedException.class,()->diagnostic.attemptCleanup(UUID.randomUUID(),Set.of("FAILED"),owner,2,()->{fail("Cleanup denial must stop retries too");return null;}));
  }
 }
 @Test void infrastructureFailureIsNotAnAuthorizationDenial() {
  assertTrue(NativeDemoDispatchDiagnostics.denied(new AccessDeniedException("source revoked")));
  assertFalse(NativeDemoDispatchDiagnostics.denied(new AccessDeniedException("wrapped",new org.springframework.dao.DataAccessResourceFailureException("offline"))));
  assertFalse(NativeDemoDispatchDiagnostics.denied(new IllegalStateException("unexpected")));
  UUID original = UUID.randomUUID();
  var expired = new DelegationAuthority.OriginalDelegationExpired(original, Instant.EPOCH, Instant.EPOCH);
  assertEquals("ORIGINAL_DELEGATION_EXPIRED", NativeDemoDispatchDiagnostics.denialReason(expired, original.toString()));
  assertNull(NativeDemoDispatchDiagnostics.denialReason(expired, UUID.randomUUID().toString()));
  assertNull(NativeDemoDispatchDiagnostics.denialReason(
      new org.springframework.dao.DataAccessResourceFailureException("offline", expired), original.toString()));
  assertEquals(2,NativeDemoDispatchDiagnostics.delay(0));assertEquals(300,NativeDemoDispatchDiagnostics.delay(1000000));
  assertFalse(NativeDemoDispatchDiagnostics.candidate().contains("BLOCKED"));
 }
 @Test void exactCheckpointRejectionStopsDispatchWithoutAcceptingUnrelatedDelegationFailures() {
  UUID parent = UUID.randomUUID(), child = UUID.randomUUID();
  var expired = new DelegationAuthority.OriginalDelegationExpired(child, Instant.EPOCH, Instant.EPOCH);
  var unavailable = new DelegationAuthority.OriginalDelegationUnavailable(child, DelegationAuthority.OriginalDelegationUnavailable.Reason.BINDING_CHANGED);
  for (var rejection : List.of(expired, unavailable)) {
   assertNull(NativeDemoDispatchDiagnostics.denialReason(rejection, parent.toString()));
   assertSame(rejection, NativeDemoDispatchDiagnostics.checkpointFailure(rejection, UUID.randomUUID()));
   RuntimeException checkpoint = NativeDemoDispatchDiagnostics.checkpointFailure(rejection, child);
   assertSame(rejection, checkpoint.getCause());
   assertEquals("ORIGINAL_AUTHORIZATION_REJECTED", NativeDemoDispatchDiagnostics.denialReason(checkpoint, parent.toString()));
  }
 }
 @Test void eachStageCapturesItsOwnRevisionBeforeExecutionNotAfterFailure() {
  UUID id=UUID.randomUUID();var first=Map.<String,Object>of("revision",1L,"dispatch_state","READY","status","PENDING","lease_token",0L);var second=Map.<String,Object>of("revision",3L,"dispatch_state","READY","status","PENDING","lease_token",0L);
  var observed=new ArrayList<Map<String,Object>>();var failure=new AccessDeniedException("batch rejected");
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->call.getMethod().getName().equals("queryForList")?(observed.isEmpty()?List.of(first):List.of(second)):RETURNS_DEFAULTS.answer(call)))) {
   var diagnostics=spy(new NativeDemoDispatchDiagnostics(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),Clock.systemUTC(),ZoneOffset.UTC));
   doAnswer(call->{assertSame(second,call.getArgument(0));assertSame(failure,call.getArgument(1));return 0;}).when(diagnostics).failed(anyMap(),any());
   diagnostics.attempt(id,Set.of("PENDING"),null,0,()->{observed.add(first);return null;});
   assertThrows(AccessDeniedException.class,()->diagnostics.attempt(id,Set.of("PENDING"),null,0,()->{observed.add(second);throw failure;}));
   verify(diagnostics).failed(second,failure);assertEquals(2,observed.size());
  }
 }
 @Test void staleOwnerAndNotYetDueObservationNeverRunsOrLabelsTheReplacement() {
  UUID id=UUID.randomUUID(),old=UUID.randomUUID(),replacement=UUID.randomUUID();
  var row=new HashMap<String,Object>();row.put("status","RUNNING");row.put("lease_owner",replacement.toString());row.put("lease_token",2L);row.put("dispatch_state","RETRY");row.put("dispatch_next_at",LocalDateTime.ofInstant(Instant.EPOCH.plusSeconds(60),ZoneOffset.UTC));
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getMethod().getName().equals("queryForList"))return List.of(row);
   if(call.getMethod().getName().equals("update"))fail("Stale scan must not mark current work blocked");
   return RETURNS_DEFAULTS.answer(call);
  }))) {
   var diagnostics=new NativeDemoDispatchDiagnostics(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),ZoneOffset.UTC);
   assertThrows(IllegalStateException.class,()->diagnostics.attempt(id,Set.of("RUNNING"),old,1,()->{fail("Old owner");return null;}));
   assertThrows(IllegalStateException.class,()->diagnostics.attempt(id,Set.of("RUNNING"),replacement,2,()->{fail("Backoff not due");return null;}));
   row.put("dispatch_next_at", java.sql.Timestamp.valueOf((LocalDateTime) row.get("dispatch_next_at")));
   assertThrows(IllegalStateException.class,()->diagnostics.attempt(id,Set.of("RUNNING"),replacement,2,()->{fail("JDBC timestamp backoff not due");return null;}));
  }
 }
 @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
 void rollbackDiagnosticUsesOwnedTransactionAndExactOriginalCasOnly(boolean cleanup) throws Exception {
  var source=mock(DataSource.class);var connection=mock(java.sql.Connection.class);
  when(source.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);
  var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
  var row=new HashMap<String,Object>();for(String key:List.of("id","scope_type","command_id","delegation_id","input_hash","definition_hash","status","lease_owner"))row.put(key,key);
  for(String key:List.of("subject_id","revision","lease_token","dispatch_revision","dispatch_attempts","cleanup_revision","cleanup_attempts"))row.put(key,1L);
  UUID delegationId = UUID.randomUUID();
  row.put("delegation_id", delegationId.toString());
  row.put("scope_id",null);var calls=new ArrayList<Object[]>();
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getMethod().getName().equals("update")) {
    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());calls.add(call.getArguments());return 0;
   }return RETURNS_DEFAULTS.answer(call);
  }))) {
   var diagnostics=new NativeDemoDispatchDiagnostics(source,manager,Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),ZoneOffset.UTC);
   var unavailable = new DelegationAuthority.OriginalDelegationUnavailable(delegationId, DelegationAuthority.OriginalDelegationUnavailable.Reason.BINDING_CHANGED);
   assertEquals(0,cleanup?diagnostics.failedCleanup(row,new AccessDeniedException("revoked")):diagnostics.failed(row,unavailable));
   var args=calls.getFirst();String statement=(String)args[0];String set=statement.substring(0,statement.indexOf(" WHERE"));
   assertFalse(set.contains("authority_until"));assertFalse(set.contains("lease_owner"));assertFalse(set.contains("delegation_id"));assertFalse(set.contains(" SET status="));
   assertTrue(statement.contains("delegation_id <=> ?"));assertTrue(statement.contains("input_hash=?"));assertTrue(statement.contains("revision=? AND status=?"));assertTrue(statement.contains("lease_token=? AND "+(cleanup?"cleanup":"dispatch")+"_revision=?"));assertFalse(set.contains((cleanup?"dispatch":"cleanup")+"_state"));
   assertEquals("BLOCKED",args[1]);
   assertEquals(cleanup ? "CLEANUP_AUTHORIZATION_REJECTED" : "ORIGINAL_DELEGATION_BINDING_CHANGED", args[2]);
   assertNull(args[3]);verify(connection).commit();
   assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
  }
 }
}
