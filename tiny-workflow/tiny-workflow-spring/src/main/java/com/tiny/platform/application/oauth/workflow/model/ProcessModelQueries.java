package com.tiny.platform.application.oauth.workflow.model;

import com.tiny.platform.workflow.api.WorkflowModelQuery;

public interface ProcessModelQueries {
    ProcessModelPage<ProcessModelSummary> list(WorkflowModelQuery query);
    ProcessModelPage<ProcessModelGroupSummary> groups(WorkflowModelQuery query);
    ProcessModelDto content(Long id);
}
