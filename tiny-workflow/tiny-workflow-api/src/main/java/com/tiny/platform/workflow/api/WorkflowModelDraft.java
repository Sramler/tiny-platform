package com.tiny.platform.workflow.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Exact persisted draft intent; authority and scope are resolved by the execution boundary. */
public record WorkflowModelDraft(String modelKey, String name, String description, String bpmnXml, String svg,
                                 Integer version, Long lockVersion) {
    public WorkflowModelDraft {
        modelKey=text(modelKey,128,true); name=text(name,200,true);
        description=text(description,1000,false); svg=text(svg,1024*1024,false);
        bpmnXml=text(bpmnXml,4*1024*1024,true);
        if (bpmnXml.getBytes(StandardCharsets.UTF_8).length>4*1024*1024
                || svg!=null && svg.getBytes(StandardCharsets.UTF_8).length>1024*1024)
            throw new IllegalArgumentException("Model content budget exceeded");
        if(version!=null && version<1 || lockVersion!=null && lockVersion<0)
            throw new IllegalArgumentException("Invalid model version");
    }
    private static String text(String value,int limit,boolean required) {
        if(value==null || value.isBlank()) { if(required) throw new IllegalArgumentException("Required model content missing"); return null; }
        String result=value.strip();
        if(result.length()>limit) throw new IllegalArgumentException("Model field budget exceeded");
        for(int i=0;i<result.length();i++) {
            char c=result.charAt(i);
            if(Character.isHighSurrogate(c)) { if(++i>=result.length() || !Character.isLowSurrogate(result.charAt(i))) throw new IllegalArgumentException("Invalid Unicode"); }
            else if(Character.isLowSurrogate(c)) throw new IllegalArgumentException("Invalid Unicode");
        }
        return result;
    }
    public String contentDigest() { return digest(bpmnXml); }
    public String descriptionDigest() { return digest(description==null?"":description); }
    public String svgDigest() { return digest(svg==null?"":svg); }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
