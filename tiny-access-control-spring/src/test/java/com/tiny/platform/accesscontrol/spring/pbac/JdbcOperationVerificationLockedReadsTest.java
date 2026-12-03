package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationVerificationStore;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind;
import java.sql.Connection;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcOperationVerificationLockedReadsTest {
    private static final Scope PLATFORM = new Scope(ScopeKind.PLATFORM, "platform");
    private static final String ACTION = "navigation:menu:read";
    private final DataSource source = mock(DataSource.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcOperationVerificationStore store = new JdbcOperationVerificationStore(jdbc);

    @Test
    void reusesAbsentPolicyOnlyUntilProjectionEndsAndReadsNewRevisionNextTime() {
        when(jdbc.getDataSource()).thenReturn(source);
        var required = new OperationVerification.Requirement(ACTION, "1", true,
            Set.of(OperationVerification.Method.PASSWORD), 60);
        when(jdbc.query(endsWith("FOR SHARE"), org.mockito.ArgumentMatchers.<RowMapper<OperationVerification.Requirement>>any(),
                eq(0L), eq(ACTION))).thenReturn(List.of(), List.of(required));

        inTransaction(Connection.TRANSACTION_REPEATABLE_READ, () -> JdbcOperationVerificationStore.reuseLockedNavigationReads(source, () -> {
            assertFalse(store.read(PLATFORM, ACTION).required());
            assertFalse(store.read(PLATFORM, ACTION).required());
            return null;
        }));
        inTransaction(Connection.TRANSACTION_REPEATABLE_READ, () -> JdbcOperationVerificationStore.reuseLockedNavigationReads(source, () -> {
            assertEquals(required, store.read(PLATFORM, ACTION));
            assertEquals(required, store.read(PLATFORM, ACTION));
            return null;
        }));
        verify(jdbc, times(2)).query(endsWith("FOR SHARE"), any(RowMapper.class), eq(0L), eq(ACTION));
    }

    @Test
    void doesNotReuseAbsentPolicyUnderReadCommitted() {
        when(jdbc.getDataSource()).thenReturn(source);
        when(jdbc.query(endsWith("FOR SHARE"), org.mockito.ArgumentMatchers.<RowMapper<OperationVerification.Requirement>>any(),
                eq(0L), eq(ACTION))).thenReturn(List.of());

        inTransaction(Connection.TRANSACTION_READ_COMMITTED, () -> JdbcOperationVerificationStore.reuseLockedNavigationReads(source, () -> {
            store.read(PLATFORM, ACTION);
            store.read(PLATFORM, ACTION);
            return null;
        }));
        verify(jdbc, times(2)).query(endsWith("FOR SHARE"), any(RowMapper.class), eq(0L), eq(ACTION));
    }

    private <T> T inTransaction(int isolation, Supplier<T> operation) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(isolation);
        TransactionSynchronizationManager.bindResource(source, new ConnectionHolder(mock(Connection.class)));
        try {
            return operation.get();
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
