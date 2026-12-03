package com.tiny.platform.infrastructure.scheduling.pbac;

import java.util.*;
import tools.jackson.databind.JsonNode;

/** Closed, caller-owned dispatch/control command; revisions never travel as JSON numbers. */
public record SchedulingRuntimeCommand(UUID commandId,String expectedTaskRevision,String expectedRootRevision,
        Long versionId,String expectedPublishedBodyRevision,String expectedRunRevision,Long instanceId,String expectedInstanceRevision) {
    public static SchedulingRuntimeCommand parse(String operation,JsonNode input){
        Set<String> fields=switch(operation){
            case "task-trigger"->Set.of("commandId","expectedTaskRevision");
            case "chain-trigger"->Set.of("commandId","expectedRootRevision","versionId","expectedPublishedBodyRevision");
            case "run-stop","run-retry"->Set.of("commandId","expectedRunRevision");
            case "node-trigger","node-retry","node-pause","node-resume"->Set.of("commandId","expectedRunRevision","instanceId","expectedInstanceRevision");
            default->throw new IllegalArgumentException("Unknown runtime command");
        };
        if(input==null||!input.isObject()||!new HashSet<>(input.propertyNames()).equals(fields))throw new IllegalArgumentException("Exact runtime command fields required");
        String command=text(input,"commandId");UUID id=UUID.fromString(command);if(!id.toString().equals(command))throw new IllegalArgumentException("Canonical command UUID required");
        return new SchedulingRuntimeCommand(id,revision(input,"expectedTaskRevision"),revision(input,"expectedRootRevision"),identifier(input,"versionId"),revision(input,"expectedPublishedBodyRevision"),revision(input,"expectedRunRevision"),identifier(input,"instanceId"),revision(input,"expectedInstanceRevision"));
    }
    private static String text(JsonNode input,String key){JsonNode value=input.get(key);if(value==null||!value.isString())throw new IllegalArgumentException("String required: "+key);return value.stringValue();}
    private static String revision(JsonNode input,String key){if(!input.has(key))return null;String value=text(input,key);if(!value.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision required");Long.parseLong(value);return value;}
    private static Long identifier(JsonNode input,String key){if(!input.has(key))return null;String value=text(input,key);if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Stable string identifier required");return Long.valueOf(value);}
}
