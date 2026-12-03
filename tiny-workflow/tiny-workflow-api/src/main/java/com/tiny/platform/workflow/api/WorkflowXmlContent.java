package com.tiny.platform.workflow.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

public record WorkflowXmlContent(String xml) {
    public WorkflowXmlContent {
        if(xml==null || xml.isBlank() || xml.length()>4*1024*1024) throw new IllegalArgumentException("XML must be between 1 byte and 4 MiB");
        if(!StandardCharsets.UTF_8.newEncoder().canEncode(xml) || xml.getBytes(StandardCharsets.UTF_8).length>4*1024*1024)
            throw new IllegalArgumentException("Invalid Unicode or XML exceeds 4 MiB");
        if(xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY")) throw new IllegalArgumentException("XML DTD and entities are not supported");
    }
    public String digest() {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(xml.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
