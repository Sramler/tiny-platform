package com.tiny.platform.tenantmanagement.application;

import java.util.Map;

/** Preparing a native onboarding request and committing that exact receipt never creates a tenant before approval. */
public interface TenantProvisionSubmission {
    record Prepare(String expectedDefinitionId,Map<String,Object> input) {
        public Prepare {if(expectedDefinitionId==null||expectedDefinitionId.isBlank()||input==null)throw new IllegalArgumentException("Exact definition and input required");input=Map.copyOf(input);}
    }
    record Commit(String expectedDefinitionId,String confirmationId) {
        public Commit {if(expectedDefinitionId==null||expectedDefinitionId.isBlank()||confirmationId==null||confirmationId.isBlank())throw new IllegalArgumentException("Exact prepared receipt required");}
    }
    record Prepared(String confirmationId,String processDefinitionId,String inputHash,String scopeType,String recordTenantId,Map<String,Object> preview) {public Prepared{preview=Map.copyOf(preview);}}
    record Submitted(String status,String requestId,String processInstanceId) {}
    Prepared prepare(Prepare command);
    Submitted submit(Commit command);
}
