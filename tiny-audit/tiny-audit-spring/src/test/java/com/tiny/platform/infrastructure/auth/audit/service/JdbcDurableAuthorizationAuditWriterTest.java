package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class JdbcDurableAuthorizationAuditWriterTest {
    private final DataSource source = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final JdbcDurableAuthorizationAuditWriter writer =
        new JdbcDurableAuthorizationAuditWriter(source, () -> {});

    @Test
    void commitsAllDecisionEvidenceInOneIndependentTransaction() throws Exception {
        prepare(Statement.SUCCESS_NO_INFO, 1);
        writer.appendAll(List.of(new AuthorizationAuditLog(), new AuthorizationAuditLog()));

        var order = inOrder(source, connection, statement);
        order.verify(source).getConnection();
        order.verify(connection).setAutoCommit(false);
        order.verify(statement, times(2)).addBatch();
        order.verify(statement).executeBatch();
        order.verify(connection).commit();
        verify(connection, never()).rollback();
    }

    @Test
    void rollsBackIncompleteBatchAndPropagatesFailure() throws Exception {
        prepare(1, Statement.EXECUTE_FAILED);
        assertThrows(DataAccessResourceFailureException.class,
            () -> writer.appendAll(List.of(new AuthorizationAuditLog(), new AuthorizationAuditLog())));
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    private void prepare(int... counts) throws Exception {
        when(source.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeBatch()).thenReturn(counts);
    }
}
