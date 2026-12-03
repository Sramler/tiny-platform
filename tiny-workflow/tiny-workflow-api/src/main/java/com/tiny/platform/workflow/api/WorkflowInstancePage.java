package com.tiny.platform.workflow.api;

import java.util.List;

/** Runtime list projection deliberately excludes process variables and history fields. */
public record WorkflowInstancePage(List<Item> content, long totalElements, int number, int size) {
    public WorkflowInstancePage { content = List.copyOf(content); }
    public record Item(String id, String processDefinitionId, String processKey, String processDefinitionName,
                       String recordTenantId, boolean suspended, String state, java.util.Set<String> allowedActions) {
        public Item { allowedActions = java.util.Set.copyOf(allowedActions); processDefinitionName = processDefinitionName == null ? "" : processDefinitionName; }
    }
}
