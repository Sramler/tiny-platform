package com.tiny.platform.application.oauth.workflow.model;

import java.time.LocalDateTime;
import java.util.List;

/** Counts and versions describe only policy-visible rows. Versions are fetched separately by modelKey. */
public record ProcessModelGroupSummary(String modelKey,String name,String scopeType,Long recordTenantId,
        Integer latestVersion,Integer latestDesignVersion,String latestStatus,Integer currentRuntimeVersion,
        String currentDeploymentId,Boolean hasUndeployedChanges,long versionCount,LocalDateTime updatedAt,
        String updatedBy,ProcessModelSummary latestModel,List<ProcessModelSummary> versions) {
    public ProcessModelGroupSummary { versions=List.copyOf(versions); }
}
