package com.tiny.platform.infrastructure.scheduling.pbac;

import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Strict envelope; no caller-supplied tenant, actor, legacy typeId or partial update. */
public record SchedulingChainCommand(UUID commandId, Long expectedRevision, SchedulingChainDefinition definition) {
    public static SchedulingChainCommand parse(String verb, JsonNode input, ObjectMapper mapper) {
        if (!Set.of("create", "update", "delete").contains(verb)) throw new IllegalArgumentException("Unknown chain command");
        var fields = new HashSet<>(Set.of("commandId"));
        if (!verb.equals("create")) fields.add("expectedRevision");
        if (!verb.equals("delete")) fields.add("definition");
        if (input == null || !input.isObject() || !new HashSet<>(input.propertyNames()).equals(fields))
            throw new IllegalArgumentException("Exact chain command fields required");
        JsonNode token = input.get("commandId");
        if (!token.isString()) throw new IllegalArgumentException("Command UUID string required");
        UUID id = UUID.fromString(token.stringValue());
        if (!id.toString().equals(token.stringValue())) throw new IllegalArgumentException("Canonical command UUID required");
        Long revision = null;
        if (!verb.equals("create")) {
            JsonNode value = input.get("expectedRevision");
            if (!value.isString() || !value.stringValue().matches("0|[1-9][0-9]{0,18}"))
                throw new IllegalArgumentException("Canonical revision string required");
            revision = Long.parseLong(value.stringValue());
        }
        return new SchedulingChainCommand(id, revision, verb.equals("delete") ? null : SchedulingChainDefinition.parse(input.get("definition")));
    }
}
