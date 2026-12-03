package com.tiny.platform.workflow.api;

/** Only search intent; scope and authorization facts are server-owned. */
public record WorkflowModelQuery(String name,String modelKey,int page,int size) {
    public WorkflowModelQuery {
        name=normalize(name,200);modelKey=normalize(modelKey,128);
        if(page<0 || page>10000 || size<1 || size>100) throw new IllegalArgumentException("Model page exceeds query budget");
    }
    private static String normalize(String value,int maximum) {
        if(value==null || value.isBlank()) return null;
        if(value.length()>maximum) throw new IllegalArgumentException("Model search exceeds length budget");
        return value.strip();
    }
}
