package com.tiny.platform.workflow.api;

import java.util.List;

/** Authorized deployment summaries; excludes definitions, XML, variables and instance statistics. */
public record WorkflowDeploymentPage(List<Item> content,long totalElements,int number,int size) {
    public WorkflowDeploymentPage { content=List.copyOf(content); }
    public record Item(String id,String name,String source,String recordTenantId,String deploymentTime,java.util.Set<String> allowedActions) {
        public Item { allowedActions=java.util.Set.copyOf(allowedActions);name=name==null?"":name;source=source==null?"":source;deploymentTime=deploymentTime==null?"":deploymentTime; }
    }
}
