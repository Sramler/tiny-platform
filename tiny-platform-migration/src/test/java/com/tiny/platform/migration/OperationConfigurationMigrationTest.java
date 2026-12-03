package com.tiny.platform.migration;

import java.sql.*;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationConfigurationMigrationTest {
    @Test void refusesAutocommitBeforeAnyConfigurationWrite() throws Exception {
        var connection=mock(Connection.class); when(connection.getAutoCommit()).thenReturn(true);
        var database=mock(Database.class); when(database.getConnection()).thenReturn(new JdbcConnection(connection));
        assertThrows(CustomChangeException.class,()->new OperationConfigurationMigration().execute(database));
        verify(connection,never()).prepareStatement(anyString());
        verify(connection,never()).createStatement();
    }
    @Test void refusesExistingConfigurationInsteadOfOverwritingIt() throws Exception {
        var connection=mock(Connection.class); var statement=mock(Statement.class);var result=mock(ResultSet.class);
        when(connection.getAutoCommit()).thenReturn(false);when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(result);when(result.next()).thenReturn(true);when(result.getLong(1)).thenReturn(1L);
        var database=mock(Database.class);when(database.getConnection()).thenReturn(new JdbcConnection(connection));
        assertThrows(CustomChangeException.class,()->new OperationConfigurationMigration().execute(database));
        verify(connection,never()).prepareStatement(anyString());
        verify(statement,never()).executeUpdate(anyString());
    }
}
