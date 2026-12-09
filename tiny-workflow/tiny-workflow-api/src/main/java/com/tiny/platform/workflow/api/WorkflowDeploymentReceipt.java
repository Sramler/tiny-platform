package com.tiny.platform.workflow.api;

import java.util.Objects;

/**
 * Receipt of a single-resource deployment. The engine definition identity is read in the same
 * authorized deployment call, so model tables can be backfilled without a second policy-fenced
 * query. Definition fields are null only when the deployment produced no process definition.
 */
public record WorkflowDeploymentReceipt(
    String deploymentId,
    String processDefinitionId,
    Integer processDefinitionVersion,
    String processDefinitionKey
) {
    public WorkflowDeploymentReceipt {
        Objects.requireNonNull(deploymentId, "deploymentId");
    }
}
