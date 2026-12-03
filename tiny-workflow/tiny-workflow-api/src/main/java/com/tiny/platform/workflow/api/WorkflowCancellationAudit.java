package com.tiny.platform.workflow.api;

import java.util.UUID;

/** Must flush business evidence in the owning source-fenced engine/receipt transaction. */
@FunctionalInterface
public interface WorkflowCancellationAudit{
    void record(long originalActor,String scopeType,Long scopeId,UUID commandId,String instanceId,String cause,String detail);
}
