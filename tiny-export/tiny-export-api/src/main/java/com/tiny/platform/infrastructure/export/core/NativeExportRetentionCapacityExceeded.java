package com.tiny.platform.infrastructure.export.core;

/** Submission or execution could not reserve a job slot or retained storage. */
public final class NativeExportRetentionCapacityExceeded extends IllegalStateException {
    public enum Reason {
        ACTIVE_JOB_LIMIT, RETAINED_JOB_LIMIT, STORAGE_BUDGET
    }

    private final Reason reason;

    public NativeExportRetentionCapacityExceeded(Reason reason) {
        super(switch (reason) {
            case ACTIVE_JOB_LIMIT -> "正在执行的导出任务已达上限，请等待任务完成后重试。";
            case RETAINED_JOB_LIMIT -> "保留的导出任务已达上限，请等待任务到期清理后重试。";
            case STORAGE_BUDGET -> "导出文件的保留空间暂时不足，请等待空间释放后重试。";
        });
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
