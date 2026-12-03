package com.tiny.platform.infrastructure.export.demo;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoMissingRowTest {
 @Test void missingOrDeletedObjectIsDeniedBeforeAnEmptyDecisionAudit() throws Exception {
  var authority=mock(NativeDemoUsageAuthority.class);var context=mock(NativeDemoUsageAuthority.Context.class);
  when(authority.execute(anySet(),any())).thenAnswer(call->((Function<NativeDemoUsageAuthority.Context,Object>)call.getArgument(1)).apply(context));
  var rows=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),authority,ignored->{});
  var jdbc=mock(JdbcTemplate.class);doReturn(List.of()).when(jdbc).query(anyString(),any(RowMapper.class),any(Object[].class));
  var field=JdbcNativeDemoUsageRows.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(rows,jdbc);
  TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);TransactionSynchronizationManager.initSynchronization();
  try {
   assertThrows(AccessDeniedException.class,()->rows.read("2"));
   assertThrows(AccessDeniedException.class,()->rows.readForEdit("2"));
   verify(authority).execute(eq(Set.of("read")),any());
   verify(authority).execute(eq(Set.of("update")),any());
   verifyNoInteractions(context);
  }
  finally {TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);TransactionSynchronizationManager.setActualTransactionActive(false);}
 }

 @Test void editCandidatesUseOnlyTheEditSourceAndApplyItsPredicateBeforePaging() throws Exception {
  var authority=mock(NativeDemoUsageAuthority.class);var context=mock(NativeDemoUsageAuthority.Context.class);
  when(authority.execute(eq(Set.of("update")),any())).thenAnswer(call->((Function<NativeDemoUsageAuthority.Context,Object>)call.getArgument(1)).apply(context));
  var deadline=java.time.Instant.parse("2030-01-01T00:00:00Z");
  when(context.rowPlan(eq("update"),anyMap(),eq(Set.of("productCode")))).thenReturn(
      new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler.Plan("d.product_code=:allowedProduct",Map.of("allowedProduct","OWNED"),deadline));
  var rows=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),authority,ignored->{});
  var named=mock(org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate.class);
  var field=JdbcNativeDemoUsageRows.class.getDeclaredField("named");field.setAccessible(true);field.set(rows,named);
  when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(0L);
  when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of());
  TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);TransactionSynchronizationManager.initSynchronization();
  try {
   assertNotNull(rows.editCandidates(Map.of("productCode","OTHER"),0,10));
   verify(authority).execute(eq(Set.of("update")),any());
   verify(context,never()).decide(eq("list"),anyString(),anyMap());
   verify(named).queryForObject(contains("d.product_code=:allowedProduct"),org.mockito.ArgumentMatchers.<Map<String,?>>argThat(values->"OWNED".equals(values.get("allowedProduct"))&&"OTHER".equals(values.get("filter_productCode"))),eq(Long.class));
   verify(named).query(contains("d.product_code=:allowedProduct"),org.mockito.ArgumentMatchers.<Map<String,?>>argThat(values->"OWNED".equals(values.get("allowedProduct"))&&values.containsKey("ownedLimit")),any(RowMapper.class));
   verify(context).guard(deadline);
  } finally {TransactionSynchronizationManager.clearSynchronization();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);TransactionSynchronizationManager.setActualTransactionActive(false);}
 }
}
