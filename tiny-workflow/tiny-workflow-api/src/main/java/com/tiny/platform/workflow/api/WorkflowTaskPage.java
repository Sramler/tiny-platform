package com.tiny.platform.workflow.api;

import java.util.List;

public record WorkflowTaskPage(List<Item> content, long totalElements, int number, int size) {
    public WorkflowTaskPage { content = List.copyOf(content); }
    public record Item(String id, String name, String assignee, String createTime, String dueDate,
                       int priority, String processInstanceId, String recordTenantId, java.util.Set<String> allowedActions,
                       String processDefinitionKey, java.util.List<String> allowedDecisions) {
        public Item {
            allowedActions = java.util.Set.copyOf(allowedActions);
            name = name == null ? "" : name; assignee = assignee == null ? "" : assignee;
            createTime = createTime == null ? "" : createTime; dueDate = dueDate == null ? "" : dueDate;
            processInstanceId = processInstanceId == null ? "" : processInstanceId;
            processDefinitionKey = processDefinitionKey == null ? "" : processDefinitionKey;
            allowedDecisions = allowedDecisions == null ? List.of() : List.copyOf(allowedDecisions);
        }

        /** Same row with the decision set the owning process definition publishes. */
        public Item withAllowedDecisions(java.util.List<String> decisions) {
            return new Item(id, name, assignee, createTime, dueDate, priority, processInstanceId,
                recordTenantId, allowedActions, processDefinitionKey, decisions);
        }
    }
}
