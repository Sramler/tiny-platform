package com.tiny.platform.application.dict.pbac;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.*;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class DictionaryProjectionPoolTest {
 @Test void fullOwnerPoolDoesNotConsumeProjectionCapacity()throws Exception{
  var driver=new StubDriver();DriverManager.registerDriver(driver);
  try(var primary=new HikariDataSource()){
   primary.setJdbcUrl("jdbc:dictionary-pool-test:isolated");primary.setMaximumPoolSize(1);primary.setMinimumIdle(0);primary.setConnectionTimeout(500);
   var managed=new DictionaryProjectionPool(primary,2,500);var reader=(HikariDataSource)managed.source();
   try(var held=primary.getConnection();var projection=reader.getConnection()){
    assertNotSame(primary,reader);assertEquals(1,primary.getHikariPoolMXBean().getActiveConnections());assertEquals(1,reader.getHikariPoolMXBean().getActiveConnections());assertTrue(driver.connections.get()>=2);
    assertEquals(2,reader.getMaximumPoolSize());assertTrue(reader.isReadOnly());assertEquals("TRANSACTION_READ_COMMITTED",reader.getTransactionIsolation());assertFalse(reader.isAutoCommit());
   }finally{managed.close();}
   assertTrue(reader.isClosed());assertFalse(primary.isClosed());
  }finally{DriverManager.deregisterDriver(driver);}
 }
 @Test void rejectsUnboundedPool(){try(var primary=new HikariDataSource()){primary.setJdbcUrl("jdbc:dictionary-pool-test:unopened");assertThrows(IllegalArgumentException.class,()->new DictionaryProjectionPool(primary,0,500));assertThrows(IllegalArgumentException.class,()->new DictionaryProjectionPool(primary,2,0));}}
 static final class StubDriver implements Driver {
  final AtomicInteger connections=new AtomicInteger();
  public Connection connect(String url,Properties properties)throws SQLException{if(!acceptsURL(url))return null;connections.incrementAndGet();var connection=mock(Connection.class);when(connection.isValid(anyInt())).thenReturn(true);when(connection.getAutoCommit()).thenReturn(true);when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);return connection;}
  public boolean acceptsURL(String url){return url!=null&&url.startsWith("jdbc:dictionary-pool-test:");}
  public DriverPropertyInfo[] getPropertyInfo(String url,Properties info){return new DriverPropertyInfo[0];}public int getMajorVersion(){return 1;}public int getMinorVersion(){return 0;}public boolean jdbcCompliant(){return false;}public Logger getParentLogger(){return Logger.getGlobal();}
 }
}
