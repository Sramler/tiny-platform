package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import java.sql.Connection;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Reads committed authority independently of a caller's old JPA/MySQL snapshot. */
public final class JdbcCurrentTenantRoleGrantReader implements TenantRoleGrantReader {
    private final DataSource source;
    private final ZoneId storedTimeZone;
    public JdbcCurrentTenantRoleGrantReader(DataSource source, ZoneId storedTimeZone) {
        this.source = Objects.requireNonNull(source); this.storedTimeZone = Objects.requireNonNull(storedTimeZone);
    }
    @Override public List<GrantView> read(long subjectId, long tenantId, String action, Instant now) {
        if (action == null) throw new IllegalArgumentException("Canonical action required");
        return readActions(subjectId, tenantId, Set.of(action), now);
    }
    public List<GrantView> readActions(long subjectId, long tenantId, Set<String> actions, Instant now) {
        try (var connection = source.getConnection()) {
            if (DataSourceUtils.isConnectionTransactional(connection, source)) {
                throw new IllegalStateException("Current grants require an independent connection");
            }
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try {
                return new JdbcTenantRoleGrantReader(new SingleConnectionDataSource(connection, true), storedTimeZone)
                    .readActions(subjectId, tenantId, actions, now);
            } finally { connection.rollback(); }
        } catch (java.sql.SQLException error) {
            throw new org.springframework.dao.DataAccessResourceFailureException("Current grant authority unavailable", error);
        }
    }
}
