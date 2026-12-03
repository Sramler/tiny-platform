package com.tiny.platform.workflow.api;

/** Search intent only. Tenant and subject never come from query parameters. */
public record WorkflowDefinitionQuery(String name,String processKey,int page,int size) {
    public WorkflowDefinitionQuery {
        name=text(name);processKey=text(processKey);
        if(page<0 || page>100_000 || size<1 || size>200) throw new IllegalArgumentException("Invalid definition page budget");
    }
    private static String text(String value) {
        if(value==null || value.isBlank()) return null;
        value=value.strip();if(value.length()>255) throw new IllegalArgumentException("Definition filter too long");return value;
    }
}
