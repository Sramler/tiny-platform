package com.tiny.platform.workflow.api;

import java.util.Map;

/** One-use command bound to the current actor and locked deployment during a synchronous transaction. */
public interface WorkflowProcessStart {
    record Context(String processKey, String processDefinitionId, String recordTenantId) {}
    Context context();
    String start(Map<String,Object> variables);
}
