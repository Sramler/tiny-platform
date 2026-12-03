package com.tiny.platform.workflow.api;

import java.util.List;

public record WorkflowTaskPage(List<Item> content, long totalElements, int number, int size) {
    public WorkflowTaskPage { content = List.copyOf(content); }
    public record Item(String id, String name, String assignee, String createTime, String dueDate,
                       int priority, String processInstanceId, String recordTenantId, java.util.Set<String> allowedActions) {
        public Item {
            allowedActions = java.util.Set.copyOf(allowedActions);
            name = name == null ? "" : name; assignee = assignee == null ? "" : assignee;
            createTime = createTime == null ? "" : createTime; dueDate = dueDate == null ? "" : dueDate;
            processInstanceId = processInstanceId == null ? "" : processInstanceId;
        }
    }
}
