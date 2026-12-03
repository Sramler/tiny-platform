package com.tiny.platform.infrastructure.export.pbac;

import java.time.LocalDateTime;
import java.util.List;

public interface ExportTaskQueries {
    /** Recorded requester is historical display data, not an authenticated principal or SELF fact. */
    record View(String id, String taskId, String tenantId, String recordedRequester, String status,
                Integer progress, String totalRows, String processedRows, Integer sheetCount,
                LocalDateTime expireAt, LocalDateTime createdAt, LocalDateTime updatedAt,
                String dispatchReason, LocalDateTime dispatchNextAt,
                String retentionReason, LocalDateTime retentionNextAt) {}
    List<View> list(boolean platform);
    View read(boolean platform, String taskId);
}
