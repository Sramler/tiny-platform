package com.tiny.platform.workflow.api;

import java.time.Instant;

/** Advisory projection. Final command repeats current policy/source/strong credential and exact object CAS checks. */
public record WorkflowCancellationPreview(String instanceId,String definitionId,String engineRevision,String requestRevision,
        String subjectId,String scopeType,String scopeId,String authorityStamp,Instant authorityUntil,String businessStatus){}
