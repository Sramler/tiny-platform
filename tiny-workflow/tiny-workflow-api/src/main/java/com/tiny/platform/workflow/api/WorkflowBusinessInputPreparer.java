package com.tiny.platform.workflow.api;

import java.util.Map;
import java.util.Set;

/** Domain-owned preparation inside the starting transaction, before input hash and engine variables are persisted. */
public interface WorkflowBusinessInputPreparer {
    Set<String> processKeys();
    Map<String,Object> prepare(String processKey,String exactDefinitionId,Map<String,Object> input);
}
