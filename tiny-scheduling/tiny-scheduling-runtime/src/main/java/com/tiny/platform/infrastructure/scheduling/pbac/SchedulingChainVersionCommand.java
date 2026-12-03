package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.*;
import tools.jackson.databind.JsonNode;
/** Native commands do not accept the former status/partial-update DTO. */
public record SchedulingChainVersionCommand(UUID commandId,String expectedChainRevision,String expectedRevision,SchedulingChainGraph graph) {
    public static SchedulingChainVersionCommand parse(String verb,JsonNode input) {
        if(!Set.of("create","update","publish","archive","delete").contains(verb))throw new IllegalArgumentException("Unknown version command");
        var fields=new HashSet<>(Set.of("commandId","expectedChainRevision"));if(!verb.equals("create"))fields.add("expectedRevision");if(Set.of("create","update","publish").contains(verb))fields.add("graph");
        SchedulingChainGraph.exact(input,fields);var token=input.get("commandId");if(!token.isString())throw new IllegalArgumentException("Canonical UUID required");var id=UUID.fromString(token.stringValue());if(!id.toString().equals(token.stringValue()))throw new IllegalArgumentException("Canonical UUID required");
        return new SchedulingChainVersionCommand(id,SchedulingChainGraph.revision(input.get("expectedChainRevision")),verb.equals("create")?null:SchedulingChainGraph.revision(input.get("expectedRevision")),Set.of("create","update","publish").contains(verb)?SchedulingChainGraph.parse(input.get("graph"),verb.equals("publish")):null);
    }
}
