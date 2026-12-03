package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import java.nio.charset.StandardCharsets;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/** Strict source field rules; no wildcard or missing-field default. */
public final class FieldRulesCodec {
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public FieldAccess.Rules decode(String document) {
        if(document==null || document.getBytes(StandardCharsets.UTF_8).length>65536)throw new IllegalArgumentException("Bounded explicit field rules required");
        var root=mapper.readTree(document);
        if(!root.isObject()||root.size()!=2||!root.has("readable")||!root.has("writable"))throw new IllegalArgumentException("Exact field rule members required");
        var values=new ArrayList<Set<String>>();
        for(String key:List.of("readable","writable")) {
            var node=root.get(key);if(!node.isArray()||node.size()>1024)throw new IllegalArgumentException("Bounded field list required");
            var names=new TreeSet<String>();for(var value:node)if(!value.isString()||!names.add(value.asString()))throw new IllegalArgumentException("Unique field names required");values.add(names);
        }
        return new FieldAccess.Rules(values.get(0),values.get(1));
    }
    public String encode(FieldAccess.Rules rules) {
        return mapper.writeValueAsString(new TreeMap<>(Map.of("readable",new TreeSet<>(rules.readable()),"writable",new TreeSet<>(rules.writable()))));
    }
}
