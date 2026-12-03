package com.tiny.platform.workflow.api;

import java.util.List;

/** Authorized definition summaries; excludes executable XML. */
public record WorkflowDefinitionPage(List<Item> content,long totalElements,int number,int size) {
    public WorkflowDefinitionPage {content=List.copyOf(content);}
    public record Item(String id,String key,String name,int version,String deploymentId,String recordTenantId,String created,boolean suspended,java.util.Set<String> allowedActions) {
        public Item {allowedActions=java.util.Set.copyOf(allowedActions);name=name==null?"":name;created=created==null?"":created;}
    }
}
