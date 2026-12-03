package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import java.sql.Connection;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Orders a same-database business transaction against policy publication. Must be acquired before
 * facts/objects are loaded and held by the owning transaction until commit. It does not fence identity
 * or grant mutations: their owning writers need their own shared ordering protocol.
 */
public final class JdbcPolicyCommitFence {
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public JdbcPolicyCommitFence(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout(5);
    }

    public void requireEpoch(long expectedEpoch) {
        if (expectedEpoch < 1) { throw new IllegalArgumentException("Active epoch required"); }
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Policy fence requires an owning writable transaction");
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            if (!DataSourceUtils.isConnectionTransactional(connection, dataSource)) {
                throw new IllegalStateException("Policy fence and business must share the transaction datasource");
            }
            Long active = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id = 1 FOR SHARE", Long.class);
            if (active == null || active != expectedEpoch) {
                throw new JdbcPolicyReleaseStore.PublicationConflictException();
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }
}
