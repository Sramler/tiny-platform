package com.tiny.platform.core.dict.pbac;

import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import javax.sql.rowset.*;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DictionaryCurrentProjectionTest {
    private final DataSource source=mock(DataSource.class);
    private final DataSource projection=mock(DataSource.class);
    @BeforeEach void owner(){TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(mock(Connection.class)));}
    @AfterEach void clear(){TransactionSynchronizationManager.unbindResourceIfPossible(source);TransactionSynchronizationManager.clear();}
    @Test void driftNeverLocksAnotherCandidateOrMapsOutput()throws Exception{
        var locks=new ArrayList<Long>();var mapped=new AtomicInteger();connections(row(10),row(5));
        assertThrows(AccessDeniedException.class,()->new DictionaryCurrentProjection(source,projection).read("SELECT id FROM dict_type",Map.of(),rows->locks.addAll(DictionaryCurrentProjection.ids(rows,"id")),(rs,index)->mapped.incrementAndGet()));
        assertEquals(List.of(10L),locks);assertEquals(0,mapped.get());verify(projection,times(2)).getConnection();verifyNoInteractions(source);
    }
    @Test void unstableProjectionNeverRunsObjectOutputMapper()throws Exception{
        connections(row(1),row(2));var mapped=new AtomicInteger();
        assertThrows(AccessDeniedException.class,()->new DictionaryCurrentProjection(source,projection).read("SELECT id FROM dict_type",Map.of(),rows->{},(rs,index)->mapped.incrementAndGet()));assertEquals(0,mapped.get());
    }
    @Test void readConnectionAlwaysRollsBackAndClosesIncludingQueryFailure()throws Exception{
        var connection=mock(Connection.class);var statement=mock(PreparedStatement.class);when(projection.getConnection()).thenReturn(connection);when(connection.prepareStatement(anyString())).thenReturn(statement);when(statement.executeQuery()).thenThrow(new SQLException("read failed"));
        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,()->new DictionaryCurrentProjection(source,projection).read("SELECT id",Map.of(),rows->{},(rs,index)->rs.getLong(1)));
        verify(connection).setReadOnly(true);verify(connection).setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);verify(connection).rollback();verify(connection).close();verify(statement).setQueryTimeout(5);
    }
    @Test void pageCarriesCountAndActualProofInSameSnapshot()throws Exception{
        connections(pageRow(42,1,7),pageRow(42,1,7));var mapped=new ArrayList<Long>();
        var result=new DictionaryCurrentProjection(source,projection).page("dict_type r","r","1=1","r.id ASC",Map.of(),org.springframework.data.domain.PageRequest.of(3,10),rows->{},(rs,index)->{mapped.add(rs.getLong("id"));return rs.getLong("id");});
        assertEquals(7,result.getTotalElements());assertTrue(result.getContent().isEmpty());assertEquals(List.of(42L),mapped);
    }
    @Test void refusesOwnerConnectionWithoutChangingItsIsolation()throws Exception{
        var owner=((ConnectionHolder)TransactionSynchronizationManager.getResource(source)).getConnection();when(projection.getConnection()).thenReturn(owner);
        assertThrows(IllegalStateException.class,()->new DictionaryCurrentProjection(source,projection).read("SELECT id",Map.of(),rows->{},(rs,index)->null));
        verify(owner,never()).setReadOnly(anyBoolean());verify(owner,never()).setTransactionIsolation(anyInt());verify(owner,never()).close();verify(owner,never()).rollback();
    }
    private CachedRowSet pageRow(long id,int proof,long total)throws Exception{
        var result=RowSetProvider.newFactory().createCachedRowSet();var metadata=new RowSetMetaDataImpl();metadata.setColumnCount(3);
        String[] names={"id","__proof","__total"};for(int i=0;i<3;i++){metadata.setColumnName(i+1,names[i]);metadata.setColumnLabel(i+1,names[i]);metadata.setColumnType(i+1,Types.BIGINT);}result.setMetaData(metadata);
        result.moveToInsertRow();result.updateLong(1,id);result.updateLong(2,proof);result.updateLong(3,total);result.insertRow();result.moveToCurrentRow();result.beforeFirst();return result;
    }
    @Test void refusesOutsideOwnerTransaction(){TransactionSynchronizationManager.setActualTransactionActive(false);assertThrows(IllegalStateException.class,()->new DictionaryCurrentProjection(source,projection).read("SELECT id",Map.of(),rows->{},(rs,index)->null));verifyNoInteractions(source);}
    private void connections(CachedRowSet... results)throws Exception{
        var connections=new ArrayList<Connection>();for(var result:results){var connection=mock(Connection.class);var statement=mock(PreparedStatement.class);when(connection.prepareStatement(anyString())).thenReturn(statement);when(statement.executeQuery()).thenReturn(result);connections.add(connection);}
        when(projection.getConnection()).thenReturn(connections.getFirst(),connections.subList(1,connections.size()).toArray(Connection[]::new));
    }
    private CachedRowSet row(long id)throws Exception{var result=RowSetProvider.newFactory().createCachedRowSet();var metadata=new RowSetMetaDataImpl();metadata.setColumnCount(1);metadata.setColumnName(1,"id");metadata.setColumnLabel(1,"id");metadata.setColumnType(1,Types.BIGINT);result.setMetaData(metadata);result.moveToInsertRow();result.updateLong(1,id);result.insertRow();result.moveToCurrentRow();result.beforeFirst();return result;}
}
