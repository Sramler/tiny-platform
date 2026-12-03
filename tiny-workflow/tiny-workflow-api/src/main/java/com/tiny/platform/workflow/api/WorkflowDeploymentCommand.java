package com.tiny.platform.workflow.api;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Server-selected origin; tenant and actor are never supplied by callers. */
public record WorkflowDeploymentCommand(String bpmnXml, String name, Source source) {
    public enum Source { MANUAL_UPLOAD, SAVED_MODEL }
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
