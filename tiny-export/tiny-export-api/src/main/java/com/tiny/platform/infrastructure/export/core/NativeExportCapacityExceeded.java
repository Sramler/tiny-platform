package com.tiny.platform.infrastructure.export.core;

/** The authorized selection exceeds this delivery mode's configured capacity. */
public final class NativeExportCapacityExceeded extends IllegalArgumentException {
    private final long maxRows;
    private final long maxValueCells;

    public NativeExportCapacityExceeded(long maxRows, long maxValueCells) {
        super("Native export capacity exceeded: maxTotalRows=" + maxRows + ", maxValueCells=" + maxValueCells);
        this.maxRows = maxRows;
        this.maxValueCells = maxValueCells;
    }

    public long maxRows() {
        return maxRows;
    }

    public long maxValueCells() {
        return maxValueCells;
    }
}
