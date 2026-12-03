package com.tiny.platform.workflow.api;

import java.util.List;

/** Explicit history projections; variables, delete reasons and business payloads are not list fields. */
public record WorkflowHistoryPage<T>(List<T> content, long totalElements, int number, int size) {
    public WorkflowHistoryPage { content = List.copyOf(content); }
    public record Instance(String id, String processDefinitionId, String processKey,
                           String startTime, String endTime, String recordTenantId, String state) {}
    public record Task(String id, String name, String assignee, String processInstanceId,
                       String startTime, String endTime, String recordTenantId, String state) {}
}
