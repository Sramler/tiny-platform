package com.tiny.platform.infrastructure.export.service;

// Stable export task lifecycle contract.

/**
 * 导出任务状态
 */
public enum ExportTaskStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELED
}
