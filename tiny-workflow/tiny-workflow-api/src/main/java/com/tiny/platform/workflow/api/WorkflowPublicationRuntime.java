package com.tiny.platform.workflow.api;

/** Runtime consumption of the current native publication, independently of UI projections. */
public interface WorkflowPublicationRuntime {
    void assertConnectorEnabled(String stableConnectorId);
    int submittedInputLimit();
}
