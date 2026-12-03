package com.tiny.platform.infrastructure.export.demo;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoPageLockTest {
 @Test void locksGenerationsBeforeExactAscendingRowsAndRetainsPageOrder() throws Exception {
  var service=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),mock(NativeDemoUsageAuthority.class),ignored->{});
  var jdbc=mock(JdbcTemplate.class);var named=mock(NamedParameterJdbcTemplate.class);inject(service,"jdbc",jdbc);inject(service,"named",named);
  var generation=UUID.randomUUID();var events=new ArrayList<String>();
  when(jdbc.queryForList(anyString(),eq(String.class),any(Object[].class))).thenAnswer(c->{events.add("generation");return List.of("PUBLISHED");});
  var a=new JdbcNativeDemoUsageRows.RowState(1,1,null,null,"a",generation,null);var b=new JdbcNativeDemoUsageRows.RowState(2,1,null,null,"b",generation,null);
  when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenAnswer(c->{String sql=c.getArgument(0);assertTrue(sql.contains("FORCE INDEX (PRIMARY)"));assertTrue(sql.contains("d.id=:pageRowId"));assertTrue(sql.endsWith("FOR SHARE OF d"));assertFalse(sql.contains("OFFSET"));Map<String,Object> values=c.getArgument(1);assertEquals("ok",values.get("status"));long id=(Long)values.get("pageRowId");events.add("row"+id);return List.of(id==1?a:b);});
  assertEquals(List.of(b,a),service.lockPage(List.of(b,a),"d.status=:status",Map.of("status","ok")));
  assertEquals(List.of("generation","row1","row2"),events);
  when(jdbc.queryForList(anyString(),eq(String.class),any(Object[].class))).thenReturn(List.of("FAILED"));
  assertThrows(RuntimeException.class,()->service.lockPage(List.of(a),"1=1",Map.of()));
 }
 @Test void changedOrRemovedCandidateFailsWithoutSubstituteScan() throws Exception {
  var service=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),mock(NativeDemoUsageAuthority.class),ignored->{});
  var named=mock(NamedParameterJdbcTemplate.class);inject(service,"named",named);
  var a=new JdbcNativeDemoUsageRows.RowState(1,1,null,null,"a",null,null);
  when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of());
  assertThrows(RuntimeException.class,()->service.lockPage(List.of(a),"1=1",Map.of()));
  verify(named,times(1)).query(anyString(),anyMap(),any(RowMapper.class));
 }
 @Test void emptyPageDoesNotLockAndChangedGenerationIsRejected() throws Exception {
  var service=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),mock(NativeDemoUsageAuthority.class),ignored->{});
  var jdbc=mock(JdbcTemplate.class);var named=mock(NamedParameterJdbcTemplate.class);inject(service,"jdbc",jdbc);inject(service,"named",named);
  assertEquals(List.of(),service.lockPage(List.of(),"1=1",Map.of()));verifyNoInteractions(jdbc,named);
  var original=new JdbcNativeDemoUsageRows.RowState(1,1,null,null,"a",null,null);
  var changed=new JdbcNativeDemoUsageRows.RowState(1,2,null,null,"b",UUID.randomUUID(),null);
  when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of(changed));
  assertThrows(RuntimeException.class,()->service.lockPage(List.of(original),"1=1",Map.of()));
  verifyNoInteractions(jdbc);
 }
 private static void inject(Object target,String field,Object value)throws Exception{var f=target.getClass().getDeclaredField(field);f.setAccessible(true);f.set(target,value);}
}
