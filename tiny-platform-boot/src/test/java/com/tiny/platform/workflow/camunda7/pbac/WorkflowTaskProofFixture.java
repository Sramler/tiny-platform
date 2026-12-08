package com.tiny.platform.workflow.camunda7.pbac;

/** Lets the engine integration test exercise the callback normally entered by the task PEP. */
public final class WorkflowTaskProofFixture {
    private WorkflowTaskProofFixture() {}

    public static void execute(AuthorizedWorkflowTask.Decision decision, Runnable work) {
        AuthorizedWorkflowTask.execute(decision,work);
    }
}
