package com.tiny.platform.workflow.api;

import java.time.Instant;
import java.util.UUID;

/** Durable native cancellation outcome; current authority is still required for replay. */
public record WorkflowCancellationReceipt(UUID commandId,String instanceId,String definitionId,String requestId,String requestRevision,
        String subjectId,String scopeType,String scopeId,String cause,String businessStatus,Instant completedAt){}
