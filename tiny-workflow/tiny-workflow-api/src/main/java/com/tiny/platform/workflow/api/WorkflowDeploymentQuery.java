package com.tiny.platform.workflow.api;

/** Search intent only. Tenant and subject never come from query parameters. */
public record WorkflowDeploymentQuery(String name,String source,int page,int size) {
    public WorkflowDeploymentQuery {
        name=text(name);source=text(source);
        if(page<0 || page>100_000 || size<1 || size>200) throw new IllegalArgumentException("Invalid deployment page budget");
    }
    private static String text(String value) {
        if(value==null || value.isBlank()) return null;
        value=value.strip();if(value.length()>255) throw new IllegalArgumentException("Deployment filter too long");return value;
    }
}
