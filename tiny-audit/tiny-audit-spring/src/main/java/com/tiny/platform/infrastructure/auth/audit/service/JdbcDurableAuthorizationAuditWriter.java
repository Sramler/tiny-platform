package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessResourceFailureException;

/** Uses a separate connection directly; never borrows the caller's transaction connection. */
public final class JdbcDurableAuthorizationAuditWriter implements DurableAuthorizationAuditWriter, AutoCloseable {
    private static final String INSERT = """
        INSERT INTO authorization_audit_log
        (tenant_id,event_type,actor_user_id,target_user_id,scope_type,scope_id,role_id,module,
         resource_permission,event_detail,result,result_reason,ip_address,created_at)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """;
    private final DataSource source;
    private final AutoCloseable owner;

    public JdbcDurableAuthorizationAuditWriter(DataSource source, AutoCloseable owner) {
        this.source = java.util.Objects.requireNonNull(source);
        this.owner = java.util.Objects.requireNonNull(owner);
    }

    @Override public AuthorizationAuditLog append(AuthorizationAuditLog entry) {
        entry.onCreate();
        try (var connection = source.getConnection()) {
            // Pool configuration must guarantee independent autocommit, never inherited transactions.
            if (!connection.getAutoCommit()) throw new SQLException("Decision audit requires autocommit");
            try (var statement = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS)) {
                statement.setQueryTimeout(5);
                bind(statement, entry);
                if (statement.executeUpdate() != 1) throw new SQLException("Decision audit insert count mismatch");
                try (var keys = statement.getGeneratedKeys()) {
                    if (!keys.next()) throw new SQLException("Decision audit generated ID missing");
                    entry.setId(keys.getLong(1));
                }
                return entry;
            }
        } catch (SQLException failure) {
            throw new DataAccessResourceFailureException("Durable authorization audit failed", failure);
        }
    }

    @Override public void appendAll(java.util.List<AuthorizationAuditLog> entries) {
        if (entries.isEmpty()) return;
        try (var connection = source.getConnection()) {
            if (!connection.getAutoCommit()) throw new SQLException("Decision audit requires autocommit on checkout");
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(INSERT)) {
                statement.setQueryTimeout(5);
                for (var entry : entries) {
                    entry.onCreate();
                    bind(statement, entry);
                    statement.addBatch();
                }
                var counts = statement.executeBatch();
                if (counts.length != entries.size()) throw new SQLException("Decision audit batch size mismatch");
                for (int count : counts) {
                    if (count != 1 && count != Statement.SUCCESS_NO_INFO)
                        throw new SQLException("Decision audit batch insert failed");
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new DataAccessResourceFailureException("Durable authorization audit batch failed", failure);
        }
    }

    private static void bind(java.sql.PreparedStatement statement, AuthorizationAuditLog entry) throws SQLException {
        statement.setObject(1, entry.getTenantId());
        statement.setString(2, entry.getEventType());
        statement.setObject(3, entry.getActorUserId());
        statement.setObject(4, entry.getTargetUserId());
        statement.setString(5, entry.getScopeType());
        statement.setObject(6, entry.getScopeId());
        statement.setObject(7, entry.getRoleId());
        statement.setString(8, entry.getModule());
        statement.setString(9, entry.getResourcePermission());
        statement.setString(10, entry.getEventDetail());
        statement.setString(11, entry.getResult());
        statement.setString(12, entry.getResultReason());
        statement.setString(13, entry.getIpAddress());
        statement.setTimestamp(14, Timestamp.valueOf(entry.getCreatedAt()));
    }

    @Override public void close() throws Exception { owner.close(); }
}
