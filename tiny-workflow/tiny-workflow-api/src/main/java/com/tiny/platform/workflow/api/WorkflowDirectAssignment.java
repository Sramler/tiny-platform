package com.tiny.platform.workflow.api;

/** A domain-owned workflow whose verified deployed model authorizes its directly assigned reviewers. */
public interface WorkflowDirectAssignment {
    String processKey();

    boolean verifiesDefinition(String definitionId, String engineTenant);
}
