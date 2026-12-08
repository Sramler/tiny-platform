package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportRetentionCapacityExceeded;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NativeExportReservationsTest {
    @Test void growUsesOnlyAvailableManifestSpaceAndKeepsTheWholeFileReserved() {
        UUID job = UUID.randomUUID();
        long fileLimit = 4_096;
        long base = fileLimit + 33_554_432L;
        long totalBudget = 2 * base + 10 * 512;
        long otherJob = base + 3 * 512;
        var held = new AtomicLong(base);
        try (var templates = mockConstruction(JdbcTemplate.class, (jdbc, construction) -> {
            when(jdbc.queryForObject(contains("WHERE id=?"), eq(Long.class), eq(job.toString())))
                    .thenAnswer(invocation -> held.get());
            when(jdbc.queryForObject(contains("SUM(storage_reservation_bytes)"), eq(Long.class)))
                    .thenAnswer(invocation -> otherJob + held.get());
            when(jdbc.update(startsWith("UPDATE pbac_export_job"), anyLong(), eq(job.toString()), anyLong()))
                    .thenAnswer(invocation -> held.compareAndSet(invocation.getArgument(3), invocation.getArgument(1)) ? 1 : 0);
        })) {
            var reservations = new NativeExportReservations(mock(DataSource.class), fileLimit, totalBudget);
            assertEquals(0, reservations.heldRows(job));
            assertEquals(2, reservations.grow(job, 2, 2));
            assertEquals(base + 2 * 512, held.get());

            // The runtime wants headroom, but the required seven rows still fit beside the other job.
            assertEquals(7, reservations.grow(job, 7, 10_000));
            assertEquals(totalBudget, held.get() + otherJob);
            var exhausted = assertThrows(NativeExportRetentionCapacityExceeded.class, () -> reservations.grow(job, 8, 10_000));
            assertEquals(NativeExportRetentionCapacityExceeded.Reason.STORAGE_BUDGET, exhausted.reason());
            assertEquals(base + 7 * 512, held.get());
            assertEquals(1, templates.constructed().size());
        }
    }
}
