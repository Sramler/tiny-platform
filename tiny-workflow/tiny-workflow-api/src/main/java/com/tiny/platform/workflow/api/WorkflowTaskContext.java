package com.tiny.platform.workflow.api;

public record WorkflowTaskContext(
    String taskId,
    String taskName,
    String taskDefinitionKey,
    String processInstanceId,
    String processDefinitionId,
    String processDefinitionKey,
    String tenantId
) {
}
