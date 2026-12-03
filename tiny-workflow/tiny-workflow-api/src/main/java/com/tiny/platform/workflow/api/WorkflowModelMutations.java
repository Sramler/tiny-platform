package com.tiny.platform.workflow.api;

import java.util.function.Supplier;

/** Executes a model mutation only after current scope, source, policy and object verification. */
public interface WorkflowModelMutations {
    <T> T save(Long modelId, WorkflowModelDraft draft, Supplier<T> operation);
    <T> T execute(String executionPoint,Long modelId,Supplier<T> operation);
}
