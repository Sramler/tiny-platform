package com.tiny.platform.infrastructure.workflow.model;

public enum WorkflowBusinessRequestStatus {
    PREPARED,
    SUBMITTED,
    START_FAILED,
    APPROVED_IN_STEP,
    REJECTED,
    APPLYING,
    APPLIED,
    COMPLETED,
    FAILED,
    CANCELLED
}
