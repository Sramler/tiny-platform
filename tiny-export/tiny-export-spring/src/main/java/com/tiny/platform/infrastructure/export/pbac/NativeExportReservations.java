package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportRetentionCapacityExceeded;
import com.tiny.platform.infrastructure.export.core.NativeExportRetentionCapacityExceeded.Reason;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Job file and metadata plus space for the manifest rows actually admitted. */
final class NativeExportReservations {
    private static final long BYTES_PER_ROW = 512;
    private static final long METADATA_BYTES = 33_554_432;
    private final JdbcTemplate jdbc;
    private final long fixedBytes;
    private final long totalBudget;

    NativeExportReservations(DataSource source, long fileLimit, long totalBudget) {
        this.jdbc = new JdbcTemplate(source);
        this.fixedBytes = Math.addExact(fileLimit, METADATA_BYTES);
        if (totalBudget < fixedBytes || totalBudget > 10_737_418_240L) {
            throw new IllegalArgumentException("Explicit bounded shared export retention budget required");
        }
        this.totalBudget = totalBudget;
    }

    long fixedBytes() { return fixedBytes; }

    void lockGlobal() {
        if (jdbc.queryForList("SELECT slot_key FROM pbac_export_capacity WHERE slot_key='GLOBAL' FOR UPDATE").size() != 1) {
            throw new IllegalStateException("Native global capacity guard missing");
        }
    }

    // A current locking read sees reservations from transactions which committed while this caller waited.
    private long availableBytes() {
        long used = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COALESCE(SUM(storage_reservation_bytes),0) FROM pbac_export_job WHERE storage_reservation_bytes>0 FOR SHARE", Long.class));
        return Math.max(0L, totalBudget - used);
    }

    void requireFileSpace() {
        if (availableBytes() < fixedBytes) throw new NativeExportRetentionCapacityExceeded(Reason.STORAGE_BUDGET);
    }

    long heldRows(UUID job) {
        long bytes = reservedBytes(job);
        // A worker with a larger file limit must reserve that difference even for an empty export.
        return bytes < fixedBytes ? -1 : (bytes - fixedBytes) / BYTES_PER_ROW;
    }

    /** Both GLOBAL and the job are locked. If only the preferred headroom is unavailable, use the space left. */
    long grow(UUID job, long requiredRows, long preferredRows) {
        long held = reservedBytes(job);
        long preferred = Math.addExact(fixedBytes, Math.multiplyExact(preferredRows, BYTES_PER_ROW));
        if (held >= preferred) return (held - fixedBytes) / BYTES_PER_ROW;
        long updated = Math.addExact(held, Math.min(preferred - held, availableBytes()));
        if (updated < Math.addExact(fixedBytes, Math.multiplyExact(requiredRows, BYTES_PER_ROW)))
            throw new NativeExportRetentionCapacityExceeded(Reason.STORAGE_BUDGET);
        if (updated > held && jdbc.update(
                "UPDATE pbac_export_job SET storage_reservation_bytes=? WHERE id=? AND storage_reservation_bytes=? AND status IN ('PENDING','RUNNING')",
                updated, job.toString(), held) != 1) {
            throw new IllegalStateException("Native export storage reservation changed");
        }
        return (updated - fixedBytes) / BYTES_PER_ROW;
    }

    private long reservedBytes(UUID job) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT storage_reservation_bytes FROM pbac_export_job WHERE id=? FOR SHARE", Long.class, job.toString()));
    }

    static final class GrowthRequired extends RuntimeException {
        final long rows;
        GrowthRequired(long rows) { this.rows = rows; }
    }

}
