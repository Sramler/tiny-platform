package com.tiny.platform.workflow.api;

import java.util.List;

/**
 * Publishes the decision values a process definition accepts at its user tasks.
 *
 * <p>The values returned here are the only decisions the task page renders, and they must be the
 * exact literals the owning process validates when it consumes the completion variables. Display
 * text stays in the UI layer: this contract carries values only.
 */
public interface WorkflowTaskDecisionSource {

    /** Process definition key this declaration applies to. */
    String processDefinitionKey();

    /** Ordered decision values; the first entry is the default selection. */
    List<String> allowedDecisions();
}
