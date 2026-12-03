package com.tiny.platform.workflow.api;

import java.util.List;

/** Authorized pure-content tools; neither operation grants permission to persist or deploy. */
public interface WorkflowContentOperations {
    Result validate(String xml);
    Result normalize(String xml);
    record Result(boolean success,boolean valid,String message,List<String> warnings,String fixedBpmnXml) {
        public Result { warnings=List.copyOf(warnings); }
    }
}
