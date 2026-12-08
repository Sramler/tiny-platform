package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode;
import com.tiny.platform.infrastructure.export.core.NativeExportCapacityExceeded;

/** Whole-job capacity, summed over the authorized selection of every sheet. */
record NativeExportCapacity(long maxRows, long maxValueCells) {
    static final long SYNC_ROWS = 100_000;
    static final long ASYNC_ROWS = 1_000_000;
    private static final long SYNC_CELLS = 2_500_000;
    private static final long ASYNC_CELLS = 25_000_000;

    static NativeExportCapacity forMode(Mode mode, long configuredRows) {
        if (configuredRows < 1 || configuredRows > ASYNC_ROWS) {
            throw new IllegalArgumentException("Configured native export capacity must be between 1 and " + ASYNC_ROWS);
        }
        return switch (mode) {
            case SYNC -> new NativeExportCapacity(Math.min(configuredRows, SYNC_ROWS), SYNC_CELLS);
            case ASYNC -> new NativeExportCapacity(configuredRows, ASYNC_CELLS);
        };
    }

    boolean fits(long rows, long valueCells) {
        return rows <= maxRows && valueCells <= maxValueCells;
    }

    void require(long rows, long valueCells) {
        if (!fits(rows, valueCells)) {
            throw new NativeExportCapacityExceeded(maxRows, maxValueCells);
        }
    }

    record Selection(long rows, long valueCells) {}
}
