package com.tiny.platform.workflow.api;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.Map;

/** Workflow owns the immutable input and exact definition/instance binding consumed by domain adapters. */
public interface WorkflowDelegationInputs {
    record Input(long requestId,long submittedSubjectId,String processKey,String definitionId,String instanceId,String hash,Map<String,Object> fields){
        public Input {fields=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));}
    }
    /** Called in the owning source-fenced transaction; lock the persisted request and exact definition. */
    Input read(DelegationAuthority.Binding binding);
}
