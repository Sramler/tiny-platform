package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.*;
import tools.jackson.databind.*;
public record SchedulingChainViewportCommand(UUID commandId,String expectedVersionRevision,String expectedViewportRevision,String viewport) {
    public static SchedulingChainViewportCommand parse(JsonNode input,ObjectMapper json){
        SchedulingChainGraph.exact(input,Set.of("commandId","expectedVersionRevision","expectedViewportRevision","viewport"));var token=input.get("commandId");if(!token.isString())throw new IllegalArgumentException("Canonical UUID required");var id=UUID.fromString(token.stringValue());if(!id.toString().equals(token.stringValue()))throw new IllegalArgumentException("Canonical UUID required");
        JsonNode view=input.get("viewport");if(!view.isNull()){SchedulingChainGraph.exact(view,Set.of("x","y","scale"));for(String key:List.of("x","y","scale"))if(!view.get(key).isNumber()||!Double.isFinite(view.get(key).asDouble()))throw new IllegalArgumentException("Finite viewport required");if(Math.abs(view.get("x").asDouble())>10000000||Math.abs(view.get("y").asDouble())>10000000||view.get("scale").asDouble()<0.01||view.get("scale").asDouble()>10)throw new IllegalArgumentException("Viewport exceeds bounds");}
        return new SchedulingChainViewportCommand(id,SchedulingChainGraph.revision(input.get("expectedVersionRevision")),SchedulingChainGraph.revision(input.get("expectedViewportRevision")),view.isNull()?null:canonicalView(view,json));
    }
    static String canonicalView(JsonNode view,ObjectMapper json){SchedulingChainGraph.exact(view,Set.of("x","y","scale"));for(String key:List.of("x","y","scale"))if(!view.get(key).isNumber()||!Double.isFinite(view.get(key).asDouble()))throw new IllegalArgumentException("Finite viewport required");if(Math.abs(view.get("x").asDouble())>10000000||Math.abs(view.get("y").asDouble())>10000000||view.get("scale").asDouble()<0.01||view.get("scale").asDouble()>10)throw new IllegalArgumentException("Viewport exceeds bounds");var normalized=json.createObjectNode();for(String key:List.of("scale","x","y"))normalized.put(key,view.get(key).asDouble());return json.writeValueAsString(normalized);}
}
