package com.tiny.platform.workflow.camunda7;

import com.tiny.platform.workflow.api.WorkflowTaskDecisionSource;
import com.tiny.platform.workflow.api.WorkflowTaskPage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the decision values a task offers from the declaration its process definition publishes.
 *
 * <p>Processes that publish no declaration keep {@link #DEFAULT_DECISIONS}, so the generic task page
 * never has to invent a vocabulary of its own.
 */
public final class WorkflowTaskDecisionResolver {

    /** Offered by every user task whose process definition publishes no declaration. */
    public static final List<String> DEFAULT_DECISIONS = List.of("APPROVE", "RETURN");

    private final Map<String, List<String>> byProcessKey;

    public WorkflowTaskDecisionResolver(List<WorkflowTaskDecisionSource> sources) {
        var declarations = new LinkedHashMap<String, List<String>>();
        for (WorkflowTaskDecisionSource source : sources) {
            String key = source.processDefinitionKey();
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("A task decision source must name its process definition key");
            }
            List<String> decisions = source.allowedDecisions();
            if (decisions == null || decisions.isEmpty()) {
                throw new IllegalArgumentException("Task decision source declares no decision: " + key);
            }
            for (String decision : decisions) {
                if (decision == null || decision.isBlank()) {
                    throw new IllegalArgumentException("Task decision values must be non-blank: " + key);
                }
            }
            if (declarations.putIfAbsent(key, List.copyOf(decisions)) != null) {
                throw new IllegalStateException("Duplicate task decision source for " + key);
            }
        }
        this.byProcessKey = Map.copyOf(declarations);
    }

    public List<String> decisions(String processDefinitionKey) {
        return processDefinitionKey == null || processDefinitionKey.isBlank()
            ? DEFAULT_DECISIONS
            : byProcessKey.getOrDefault(processDefinitionKey, DEFAULT_DECISIONS);
    }

    /** Fills the decision set of every row that does not carry one yet. */
    public WorkflowTaskPage apply(WorkflowTaskPage page) {
        if (page == null) return null;
        var content = page.content().stream()
            .map(item -> item.allowedDecisions().isEmpty()
                ? item.withAllowedDecisions(decisions(item.processDefinitionKey()))
                : item)
            .toList();
        return new WorkflowTaskPage(content, page.totalElements(), page.number(), page.size());
    }
}
