package com.tiny.platform.workflow.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Document;

/**
 * Dispatches model-skeleton validation to the declaration published by each process definition.
 *
 * <p>Mirrors {@link WorkflowTaskDecisionResolver}: declarations are collected once, indexed by
 * process key, and processes without a declaration keep the generic validation result unchanged.
 * The same resolver can later be reused by the runtime definition check without duplicating rules.
 */
public final class WorkflowModelInvariantResolver {

    private final Map<String, WorkflowModelInvariantSource> byProcessKey;

    public WorkflowModelInvariantResolver(List<WorkflowModelInvariantSource> sources) {
        var declarations = new LinkedHashMap<String, WorkflowModelInvariantSource>();
        List<WorkflowModelInvariantSource> candidates = sources == null
            ? List.<WorkflowModelInvariantSource>of() : sources;
        for (WorkflowModelInvariantSource source : candidates) {
            if (source == null) {
                throw new IllegalArgumentException("A model invariant source must not be null");
            }
            String key = source.processDefinitionKey();
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("A model invariant source must name its process definition key");
            }
            if (declarations.putIfAbsent(key, source) != null) {
                throw new IllegalStateException("Duplicate model invariant source for " + key);
            }
        }
        this.byProcessKey = Map.copyOf(declarations);
    }

    /** Whether the given process publishes a skeleton declaration. */
    public boolean declares(String processDefinitionKey) {
        return processDefinitionKey != null && byProcessKey.containsKey(processDefinitionKey);
    }

    /** Skeleton errors for the process, or an empty list when it publishes no declaration. */
    public List<String> validate(String processDefinitionKey, Document bpmn) {
        WorkflowModelInvariantSource source = processDefinitionKey == null
            ? null : byProcessKey.get(processDefinitionKey);
        if (source == null || bpmn == null) {
            return List.of();
        }
        List<String> errors = source.validate(bpmn);
        return errors == null || errors.isEmpty() ? List.of() : List.copyOf(errors);
    }
}
