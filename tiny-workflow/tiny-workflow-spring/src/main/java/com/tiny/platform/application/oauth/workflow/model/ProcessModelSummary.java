package com.tiny.platform.application.oauth.workflow.model;

import java.time.LocalDateTime;
import java.util.Set;

/** Summary projection deliberately has no BPMN, SVG or validation payload. */
public record ProcessModelSummary(Long id,String modelKey,String name,String description,String scopeType,
        Long recordTenantId,String status,String runtimeState,Integer version,String validationStatus,
        String deploymentId,String processDefinitionId,String processDefinitionKey,Integer processDefinitionVersion,
        String createdBy,LocalDateTime createdAt,String updatedBy,LocalDateTime updatedAt,String deployedBy,
        LocalDateTime deployedAt,Long lockVersion,Set<String> allowedActions) {
    public ProcessModelSummary { allowedActions=Set.copyOf(allowedActions); }
    public ProcessModelSummary withActions(Set<String> actions) {
        return new ProcessModelSummary(id,modelKey,name,description,scopeType,recordTenantId,status,runtimeState,version,validationStatus,
            deploymentId,processDefinitionId,processDefinitionKey,processDefinitionVersion,createdBy,createdAt,updatedBy,updatedAt,deployedBy,deployedAt,lockVersion,actions);
    }
}
