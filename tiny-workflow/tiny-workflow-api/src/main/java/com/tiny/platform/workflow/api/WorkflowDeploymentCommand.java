package com.tiny.platform.workflow.api;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Server-selected origin; tenant and actor are never supplied by callers.
 * Deployment writes are only ever reached through the governed model rail
 * (ProcessModelService.deployAuthorized), so SAVED_MODEL is the sole allowed source.
 * The former MANUAL_UPLOAD direct-upload entry was retired by design doc §12.1.1.
 */
public record WorkflowDeploymentCommand(String bpmnXml, String name, Source source) {
    public enum Source { SAVED_MODEL }
    public WorkflowDeploymentCommand {
        Objects.requireNonNull(source, "source");
        if (bpmnXml == null || bpmnXml.isBlank() || bpmnXml.getBytes(StandardCharsets.UTF_8).length > 4 * 1024 * 1024) {
            throw new IllegalArgumentException("BPMN content is required and limited to 4 MiB");
        }
        if (name == null || name.isBlank() || !name.equals(name.strip()) || name.length() > 255) {
            throw new IllegalArgumentException("Canonical deployment name is required (maximum 255 characters)");
        }
    }
}
