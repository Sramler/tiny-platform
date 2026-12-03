package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Strict canonical ceiling document, reusing the native condition codec. */
public final class GrantAuthorityLimitsCodec {
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxStringLength(65536).build()).build())
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final PolicyReleaseCodec conditions=new PolicyReleaseCodec();
    public GrantAuthorityLimits decode(String document){
        if(document==null||document.getBytes(StandardCharsets.UTF_8).length>65536)throw new IllegalArgumentException("Bounded grant limit document required");
        var root=mapper.readTree(document);exact(root,Set.of("mode","limits"));
        if(!root.get("mode").isString()||!root.get("limits").isArray()||root.get("limits").size()>64)throw new IllegalArgumentException("Typed grant limits required");
        var values=new ArrayList<GrantAuthorityLimits.Entry>();
        for(var value:root.get("limits")){exact(value,value.has("fieldRules")?Set.of("action","resourceType","condition","fieldRules"):Set.of("action","resourceType","condition"));
            if(!value.get("action").isString()||!value.get("resourceType").isString())throw new IllegalArgumentException("Exact ceiling action/resource required");
            values.add(new GrantAuthorityLimits.Entry(value.get("action").asString(),value.get("resourceType").asString(),conditions.decodeCondition(mapper.writeValueAsBytes(value.get("condition"))),value.has("fieldRules")?new FieldRulesCodec().decode(mapper.writeValueAsString(value.get("fieldRules"))):null));
        }
        return new GrantAuthorityLimits(GrantAuthorityLimits.Mode.valueOf(root.get("mode").asString()),values);
    }
    public String encode(GrantAuthorityLimits value){
        var root=mapper.createObjectNode();root.put("mode",value.mode().name());var values=root.putArray("limits");
        for(var entry:value.limits()){var item=values.addObject();item.put("action",entry.action());item.put("resourceType",entry.resourceType());item.set("condition",mapper.readTree(conditions.encodeCondition(entry.condition())));if(entry.fieldRules()!=null)item.set("fieldRules",mapper.readTree(new FieldRulesCodec().encode(entry.fieldRules())));}
        String result=mapper.writeValueAsString(root);decode(result);return result;
    }
    public void validate(GrantAuthorityLimits limits,OperationRegistry registry){
        for(var entry:limits.limits()){
            if(entry.action().equals(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action())))throw new IllegalArgumentException("Bounded authority cannot delegate grant administration");
            var operation=registry.requireAction(entry.action());if(!operation.resourceType().equals(entry.resourceType()))throw new IllegalArgumentException("Ceiling resource differs from registered action");
            operation.attributeSchema().validate(entry.condition());
            if(entry.fieldRules()!=null){if(operation.fieldCapabilities()==null)throw new IllegalArgumentException("Action has no executable field capability");operation.fieldCapabilities().validate(entry.fieldRules());}
            if(com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.referenced(java.util.List.of(entry.condition())).stream()
                .anyMatch(a->a.namespace()==PolicyModel.Namespace.SUBJECT&&!a.name().equals("id")))
                throw new IllegalArgumentException("Grant ceiling issuer binding currently supports SUBJECT.id only");
            com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(entry.condition());
        }
    }
    private static void exact(JsonNode node,Set<String> keys){
        if(node==null||!node.isObject()||node.size()!=keys.size()||keys.stream().anyMatch(key->!node.hasNonNull(key)))throw new IllegalArgumentException("Exact grant limit fields required");
    }
}
