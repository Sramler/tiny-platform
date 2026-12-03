package com.tiny.platform.infrastructure.export.demo;
import java.util.*;import java.time.*;import java.util.function.Function;import javax.sql.DataSource;
import com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;
class NativeDemoGenerationRetryTransactionTest {
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
 void rejectedOriginalDelegationCannotBeReplacedByCurrentRetryGrant(boolean unavailable)throws Exception{
  var authority=mock(NativeDemoUsageAuthority.class);var store=mock(JdbcNativeDemoGenerationStore.class);var resolver=mock(NativeDemoGenerationResolver.class);var delegations=mock(DelegationAuthority.class);var current=mock(NativeDemoUsageAuthority.Context.class);
  set(current,"actor",1481L);set(current,"platformScope",true);
  UUID id=UUID.randomUUID(),delegation=UUID.randomUUID();Instant now=Instant.now();
  var state=new JdbcNativeDemoGenerationStore.State(id,UUID.randomUUID(),1481,"PLATFORM",null,"a".repeat(64),"b".repeat(64),null,0,"PENDING",1,delegation,now.plusSeconds(30),null,0,null);
  when(store.routingHint(id)).thenReturn(state);when(resolver.parent(state)).thenReturn(List.of());
  when(authority.execute(eq(Set.of("retry")),any())).thenAnswer(c->((Function<NativeDemoUsageAuthority.Context,Object>)c.getArgument(1)).apply(current));
  RuntimeException rejection = unavailable
      ? new DelegationAuthority.OriginalDelegationUnavailable(delegation, DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND)
      : new AccessDeniedException("Original source revoked");
  when(authority.heldDelegated(eq(delegations),eq(delegation),eq(List.of()),eq(NativeDemoGenerationResolver.WORKLOAD),eq(DelegationAuthority.Stage.CLAIM),eq(Set.of("generate","create")),any())).thenThrow(rejection);
  var service=new JdbcNativeDemoGenerationRetry(mock(DataSource.class),authority,store,resolver,delegations,Clock.fixed(now,ZoneOffset.UTC));var jdbc=mock(JdbcTemplate.class);set(service,"jdbc",jdbc);
  assertThrows(AccessDeniedException.class,()->service.retry(id,new NativeDemoGenerationRetry.Command(UUID.randomUUID(),"1","0")));
  verifyNoInteractions(jdbc);verify(store,never()).lock(any());
 }
 @Test void staleCasWritesNoReceiptAndDuplicateReceiptEscapesForTransactionRollback(){
  var jdbc=mock(JdbcTemplate.class);UUID job=UUID.randomUUID();var state=new JdbcNativeDemoGenerationStore.State(job,UUID.randomUUID(),1481,"PLATFORM",null,"a".repeat(64),"b".repeat(64),null,0,"PENDING",7,UUID.randomUUID(),Instant.now().plusSeconds(30),null,0,null);
  var command=new NativeDemoGenerationRetry.Command(UUID.randomUUID(),"7","2");
  when(jdbc.update(anyString(),any(Object[].class))).thenReturn(0);
  assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationRetry.persistRetryHeld(jdbc,state,1481,command));
  verify(jdbc,times(1)).update(anyString(),any(Object[].class));
  reset(jdbc);
  when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);if(sql.startsWith("INSERT"))throw new org.springframework.dao.DuplicateKeyException("duplicate");assertTrue(sql.contains("revision=? AND dispatch_revision=?"));assertTrue(sql.contains("lease_owner IS NULL AND lease_token=0 AND delegation_id=? AND input_hash=?"));assertFalse(sql.contains("authority_until="));return 1;});
  assertThrows(NativeDemoGenerationRetry.Conflict.class,()->JdbcNativeDemoGenerationRetry.persistRetryHeld(jdbc,state,1481,command));
 }
 @Test void duplicateReceiptRollsBackOwnedJdbcTransaction()throws Exception{
  var source=mock(DataSource.class);var connection=mock(java.sql.Connection.class);var update=mock(java.sql.PreparedStatement.class);var insert=mock(java.sql.PreparedStatement.class);var metadata=mock(java.sql.DatabaseMetaData.class);
  when(update.getConnection()).thenReturn(connection);when(insert.getConnection()).thenReturn(connection);when(source.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);when(connection.getMetaData()).thenReturn(metadata);when(metadata.getDatabaseProductName()).thenReturn("MySQL");
  when(metadata.getDriverName()).thenReturn("MySQL Connector/J");
  var parameters=mock(java.sql.ParameterMetaData.class);
  when(update.getParameterMetaData()).thenReturn(parameters);when(insert.getParameterMetaData()).thenReturn(parameters);
  when(parameters.getParameterType(anyInt())).thenReturn(java.sql.Types.BIGINT);
  when(connection.prepareStatement(startsWith("UPDATE"))).thenReturn(update);when(connection.prepareStatement(startsWith("INSERT"))).thenReturn(insert);when(update.executeUpdate()).thenReturn(1);when(insert.executeUpdate()).thenThrow(new java.sql.SQLIntegrityConstraintViolationException("duplicate","23505",1062));
  var state=new JdbcNativeDemoGenerationStore.State(UUID.randomUUID(),UUID.randomUUID(),1481,"PLATFORM",null,"a".repeat(64),"b".repeat(64),null,0,"PENDING",7,UUID.randomUUID(),Instant.now().plusSeconds(30),null,0,null);
  var transaction=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
  assertThrows(NativeDemoGenerationRetry.Conflict.class,()->transaction.execute(status->JdbcNativeDemoGenerationRetry.persistRetryHeld(new JdbcTemplate(source),state,1481,new NativeDemoGenerationRetry.Command(UUID.randomUUID(),"7","2"))));
  verify(update).executeUpdate();verify(connection).rollback();verify(connection,never()).commit();
 }
 private static void set(Object target,String name,Object value)throws Exception{var f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
}
