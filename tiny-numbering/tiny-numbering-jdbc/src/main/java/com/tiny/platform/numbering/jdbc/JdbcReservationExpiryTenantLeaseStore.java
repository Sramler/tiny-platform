package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.ReservationExpiryTenantLease;
import com.tiny.platform.numbering.core.ReservationExpiryTenantLeaseStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;

public final class JdbcReservationExpiryTenantLeaseStore implements ReservationExpiryTenantLeaseStore {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcReservationExpiryTenantLeaseStore(JdbcClient jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public Optional<ReservationExpiryTenantLease> claim(Instant now, Instant leaseUntil) {
        Optional<ReservationExpiryTenantLease> result = transactions.execute(status -> {
            jdbc.sql("""
                            INSERT IGNORE INTO numbering_reservation_expiry_lease
                              (tenant_id, lease_version, next_scan_at, created_at, updated_at)
                            SELECT DISTINCT tenant_id, 0, :now, :now, :now
                            FROM document_number_allocation
                            WHERE status = 'RESERVED' AND expires_at IS NOT NULL AND expires_at <= :now
                            """).param("now", now).update();
            var candidate = jdbc.sql("""
                            SELECT l.tenant_id, l.lease_version
                            FROM numbering_reservation_expiry_lease l
                            WHERE l.next_scan_at <= :now
                              AND (l.lease_until IS NULL OR l.lease_until <= :now)
                              AND EXISTS (SELECT 1 FROM document_number_allocation a
                                WHERE BINARY a.tenant_id = BINARY l.tenant_id AND a.status = 'RESERVED'
                                  AND a.expires_at IS NOT NULL AND a.expires_at <= :now)
                            ORDER BY l.next_scan_at, l.tenant_id LIMIT 1
                            FOR UPDATE SKIP LOCKED
                            """).param("now", now)
                    .query((rs, rowNum) -> new ReservationExpiryTenantLease(
                            rs.getString("tenant_id"), rs.getLong("lease_version"))).optional();
            candidate.ifPresent(lease -> jdbc.sql("""
                            UPDATE numbering_reservation_expiry_lease
                            SET lease_until = :leaseUntil, lease_version = lease_version + 1,
                                attempts = attempts + 1, last_error = NULL, updated_at = :now
                            WHERE tenant_id = :tenantId AND lease_version = :leaseVersion
                            """).param("leaseUntil", leaseUntil).param("now", now)
                    .param("tenantId", lease.tenantId()).param("leaseVersion", lease.leaseVersion()).update());
            return candidate.map(value -> new ReservationExpiryTenantLease(
                    value.tenantId(), value.leaseVersion() + 1));
        });
        return result == null ? Optional.empty() : result;
    }

    @Override
    public void complete(ReservationExpiryTenantLease lease, Instant nextScanAt, Instant now) {
        update(lease, nextScanAt, null, now);
    }

    @Override
    public void fail(ReservationExpiryTenantLease lease, String error, Instant nextScanAt, Instant now) {
        update(lease, nextScanAt, error, now);
    }

    private void update(ReservationExpiryTenantLease lease, Instant nextScanAt, String error, Instant now) {
        jdbc.sql("""
                        UPDATE numbering_reservation_expiry_lease
                        SET lease_until = NULL, next_scan_at = :nextScanAt,
                            last_error = :error, updated_at = :now
                        WHERE tenant_id = :tenantId AND lease_version = :leaseVersion
                        """).param("nextScanAt", nextScanAt).param("error", error).param("now", now)
                .param("tenantId", lease.tenantId()).param("leaseVersion", lease.leaseVersion()).update();
    }
}
