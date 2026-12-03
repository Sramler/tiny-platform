package com.tiny.platform.workflow.api;

import java.util.Map;

/** Commands bound to the authorized task and valid only during its synchronous transaction callback. */
public interface WorkflowTaskCompletion {
    WorkflowTaskContext context();
    void complete(Map<String, Object> variables);
    /** Reads only the bound instance after consuming the task command, inside the same transaction. */
    boolean hasRemainingTasks();
    /** Requires independent instance deletion authorization; consumes this task-bound command. */
    void terminateInstance();
}
