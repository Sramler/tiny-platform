package com.tiny.platform.workflow.api;

/** A caller authorized for the task attempted to change an ended workflow task. */
public final class WorkflowTaskEnded extends RuntimeException {
    public static final String CODE = "WORKFLOW_TASK_ENDED";

    public WorkflowTaskEnded() {
        super("该待办已结束，请刷新待办列表");
    }
}
