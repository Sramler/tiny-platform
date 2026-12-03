package com.tiny.platform.core.dict.pbac;

import java.lang.reflect.Field;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.mockito.Mockito.*;

/** Exact parent anchors must not regress to an unrelated whole-dictionary lock. */
class DictionaryReadLockScopeTest {
 @Test void platformTypeSelectionLocksOnlyItsParent() throws Exception {
  var queries=new PlatformDictionaryQueries(mock(DataSource.class),mock(DataSource.class),mock(PlatformDictionaryTransaction.class),JsonMapper.builder().build());
  var jdbc=mock(JdbcTemplate.class);inject(queries,jdbc);
  var method=PlatformDictionaryQueries.class.getDeclaredMethod("lockTypeSelection",Long.class,String.class);method.setAccessible(true);
  method.invoke(queries,42L,null);
  verify(jdbc).queryForList("SELECT id FROM dict_type WHERE id=? AND tenant_id IS NULL FOR SHARE",42L);verifyNoMoreInteractions(jdbc);
 }
 @Test void tenantCodeSelectionLocksOnlyItsBaselineAndOwnedNamespace() throws Exception {
  var queries=new TenantDictionaryQueries(mock(DataSource.class),mock(DataSource.class),mock(TenantDictionaryTransaction.class),JsonMapper.builder().build());
  var jdbc=mock(JdbcTemplate.class);inject(queries,jdbc);
  var method=TenantDictionaryQueries.class.getDeclaredMethod("lockTypeSelection",long.class,Long.class,String.class);method.setAccessible(true);
  method.invoke(queries,7L,null,"COUNTRY");
  verify(jdbc).queryForList("SELECT id FROM dict_type WHERE (tenant_id IS NULL OR tenant_id=?) AND dict_code=? AND BINARY dict_code=BINARY ? ORDER BY id FOR SHARE",7L,"COUNTRY","COUNTRY");verifyNoMoreInteractions(jdbc);
 }
 private static void inject(Object target,JdbcTemplate jdbc)throws Exception{Field field=target.getClass().getDeclaredField("jdbc");field.setAccessible(true);field.set(target,jdbc);}
}
