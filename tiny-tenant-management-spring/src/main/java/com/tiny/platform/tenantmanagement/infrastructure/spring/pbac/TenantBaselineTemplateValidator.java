package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.workflow.api.WorkflowAssetPayloadValidator;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Tenant baselines carry explicit native grants, never inferred carrier-role relations. */
@Component
public final class TenantBaselineTemplateValidator implements WorkflowAssetPayloadValidator {
    private final OperationRegistry registry;
    private final ObjectMapper mapper;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public TenantBaselineTemplateValidator(OperationRegistry registry,ObjectMapper mapper){this.registry=registry;this.mapper=mapper;}
    @Override public String assetType(){return "TEMPLATE";}
    @Override public Map<String,Object> validate(String key,Map<String,Object> payload) {
        if(key==null || !key.matches("[a-z][a-z0-9_-]{0,63}"))throw invalid();
        exact(payload,Set.of("schemaVersion","templateKind","roles","carriers","policies"));
        if(!(payload.get("schemaVersion") instanceof Number number) || !"1".equals(number.toString())
            || !"TENANT_BASELINE".equals(payload.get("templateKind")))throw invalid();
        var roles=list(payload.get("roles"),1,100);var codes=new HashSet<String>();int administrators=0,totalGrants=0;
        var canonicalRoles=new ArrayList<Map<String,Object>>();
        for(var raw:roles){
            var role=object(raw);exact(role,Set.of("code","name","description","initialAdministrator","grants"));
            String code=text(role,"code",50);if(!code.matches("ROLE_[A-Z0-9_]{1,45}") || !codes.add(code))throw invalid();
            String name=text(role,"name",50),description=optionalText(role,"description",100);
            if(!(role.get("initialAdministrator") instanceof Boolean administrator))throw invalid();
            if(administrator)administrators++;
            var actions=new HashSet<String>();var grants=new ArrayList<Map<String,Object>>();
            for(var grantRaw:list(role.get("grants"),0,512)){
                if(++totalGrants>512)throw invalid();
                var grant=object(grantRaw);
                var grantKeys=new HashSet<>(Set.of("action","condition"));
                if(grant.containsKey("grantLimits"))grantKeys.add("grantLimits");
                if(grant.containsKey("fieldRules"))grantKeys.add("fieldRules");
                exact(grant,grantKeys);String action=text(grant,"action",128);
                if(!actions.add(action) || !registry.allowsTenantTemplate(action))throw invalid();
                var operation=registry.requireAction(action);
                var condition=codec.decodeCondition(mapper.writeValueAsBytes(object(grant.get("condition"))));
                com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(condition);
                operation.attributeSchema().validate(condition);
                var canonicalGrant=new LinkedHashMap<String,Object>();
                canonicalGrant.put("action",action);canonicalGrant.put("condition",mapper.readValue(codec.encodeCondition(condition),Map.class));
                if(operation.fieldCapabilities()!=null){
                    if(!grant.containsKey("fieldRules"))throw new IllegalArgumentException("Template field capabilities require explicit field rules");
                    var fieldCodec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.FieldRulesCodec();
                    var fields=fieldCodec.decode(mapper.writeValueAsString(object(grant.get("fieldRules"))));
                    operation.fieldCapabilities().validate(fields);
                    canonicalGrant.put("fieldRules",mapper.readValue(fieldCodec.encode(fields),Map.class));
                }else if(grant.containsKey("fieldRules"))throw invalid();
                if(action.equals(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action()))){
                    if(!grant.containsKey("grantLimits"))throw new IllegalArgumentException("Template grant administration requires explicit ceilings");
                    var limitsCodec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantAuthorityLimitsCodec();
                    var limits=limitsCodec.decode(mapper.writeValueAsString(object(grant.get("grantLimits"))));limitsCodec.validate(limits,registry);
                    canonicalGrant.put("grantLimits",mapper.readValue(limitsCodec.encode(limits),Map.class));
                }else{
                    if(grant.containsKey("grantLimits"))throw invalid();
                }
                grants.add(Map.copyOf(canonicalGrant));
            }
            canonicalRoles.add(Map.of("code",code,"name",name,"description",description,"initialAdministrator",administrator,"grants",List.copyOf(grants)));
        }
        if(administrators!=1)throw invalid();
        var policies=new ArrayList<Map<String,Object>>();var policyIds=new HashSet<String>();
        for(var raw:list(payload.get("policies"),1,512)){
            var policy=object(raw);exact(policy,Set.of("id","action","effect","condition","obligations"));
            String id=text(policy,"id",128),action=text(policy,"action",128),effect=text(policy,"effect",8);
            if(!id.matches("[a-z][a-z0-9_.:-]{0,127}") || !policyIds.add(id)
                || !registry.allowsTenantTemplate(action)
                || !Set.of("ALLOW","DENY").contains(effect))throw invalid();
            var operation=registry.requireAction(action);
            var condition=codec.decodeCondition(mapper.writeValueAsBytes(object(policy.get("condition"))));
            com.tiny.platform.accesscontrol.application.pbac.OperationVerification.requireResourceConfiguration(condition);
                operation.attributeSchema().validate(condition);
            // This owner has no obligation executors. Unsupported obligations must never become an allow.
            list(policy.get("obligations"),0,0);
            policies.add(Map.of("id",id,"action",action,"effect",effect,
                "condition",mapper.readValue(codec.encodeCondition(condition),Map.class),"obligations",List.of()));
        }
        var carriers=new ArrayList<Map<String,Object>>();var keys=new HashMap<String,String>();
        for(var raw:list(payload.get("carriers"),0,2048)){
            var carrier=object(raw);exact(carrier,Set.of("key","type","parentKey","definition","requirements"));
            String carrierKey=text(carrier,"key",128),type=text(carrier,"type",16);
            if(!carrierKey.matches("[a-z][a-z0-9_.:-]{0,127}") || !Set.of("directory","menu","ui_action","api_endpoint").contains(type)
                || keys.putIfAbsent(carrierKey,type)!=null)throw invalid();
            String parent=optionalText(carrier,"parentKey",128);
            var definition=object(carrier.get("definition"));
            Set<String> fields=switch(type){
                case "directory","menu"->Set.of("name","path","component","redirect","icon","title","sort","hidden","keepAlive","enabled");
                case "ui_action"->Set.of("name","code","pagePath","title","sort","enabled");
                default->Set.of("name","method","uriTemplate","executionPoint","enabled");
            };
            if(!fields.containsAll(definition.keySet()))throw invalid();
            text(definition,"name",100);flag(definition,"enabled");
            if(definition.containsKey("title"))text(definition,"title",100);
            if(definition.containsKey("sort"))integer(definition.get("sort"),0,Integer.MAX_VALUE);
            for(String field:List.of("path","component","redirect","icon"))if(definition.containsKey(field))optionalText(definition,field,200);
            for(String field:List.of("hidden","keepAlive"))if(definition.containsKey(field))flag(definition,field);
            if(type.equals("api_endpoint")){
                String method=text(definition,"method",10),uri=text(definition,"uriTemplate",200),point=text(definition,"executionPoint",128);
                if(!Set.of("GET","POST","PUT","PATCH","DELETE").contains(method) || !uri.startsWith("/") || uri.contains("*") || uri.contains("?") || uri.contains("#"))throw invalid();
                registry.requireExecutionPoint(point);
            }
            if(type.equals("ui_action")){
                text(definition,"code",100);String path=text(definition,"pagePath",200);
                if(!path.startsWith("/") || path.contains("?") || path.contains("#"))throw invalid();
            }
            if(type.equals("menu"))text(definition,"path",200);
            var requirements=new ArrayList<Map<String,Object>>();var unique=new HashSet<String>();
            for(var requirementRaw:list(carrier.get("requirements"),0,256)){
                var requirement=object(requirementRaw);exact(requirement,Set.of("group","action","negated"));
                int group=integer(requirement.get("group"),0,255);String action=text(requirement,"action",128);
                registry.requireAction(action);boolean negated=flag(requirement,"negated");
                if(!unique.add(group+":"+action+":"+negated))throw invalid();
                requirements.add(Map.of("group",group,"action",action,"negated",negated));
            }
            carriers.add(Map.of("key",carrierKey,"type",type,"parentKey",parent,"definition",Map.copyOf(definition),"requirements",List.copyOf(requirements)));
        }
        var parents=new HashMap<String,String>();
        for(var carrier:carriers){String id=(String)carrier.get("key"),parent=(String)carrier.get("parentKey");parents.put(id,parent);
            if(!parent.isEmpty() && !Set.of("directory","menu").contains(keys.get(parent)))throw invalid();
            if("ui_action".equals(carrier.get("type")) && !parent.isEmpty()){
                var parentDefinition=carriers.stream().filter(value->parent.equals(value.get("key"))).findFirst().orElseThrow(TenantBaselineTemplateValidator::invalid);
                if(!Objects.equals(object(carrier.get("definition")).get("pagePath"),object(parentDefinition.get("definition")).get("path")))throw invalid();
            }
            var seen=new HashSet<String>();String node=id;
            while(node!=null && !node.isEmpty()){if(!seen.add(node))throw invalid();node=parents.get(node);}
        }
        if(mapper.writeValueAsBytes(payload).length>1048576)throw invalid();
        return Map.of("schemaVersion",1,"templateKind","TENANT_BASELINE","roles",List.copyOf(canonicalRoles),"carriers",List.copyOf(carriers),"policies",List.copyOf(policies));
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Complete native tenant baseline schema required");}
    private static void exact(Map<String,Object> map,Set<String> keys){if(!map.keySet().equals(keys))throw invalid();}
    @SuppressWarnings("unchecked") private static Map<String,Object> object(Object raw){if(!(raw instanceof Map<?,?> map) || map.keySet().stream().anyMatch(k->!(k instanceof String)))throw invalid();return (Map<String,Object>)map;}
    private static List<?> list(Object raw,int min,int max){if(!(raw instanceof List<?> list)||list.size()<min||list.size()>max)throw invalid();return list;}
    private static String text(Map<String,Object> map,String key,int max){if(!(map.get(key) instanceof String value)||value.isBlank()||!value.equals(value.strip())||value.length()>max)throw invalid();return value;}
    private static String optionalText(Map<String,Object> map,String key,int max){if(!(map.get(key) instanceof String value)||!value.equals(value.strip())||value.length()>max)throw invalid();return value;}
    private static boolean flag(Map<String,Object> map,String key){if(!(map.get(key) instanceof Boolean value))throw invalid();return value;}
    private static int integer(Object raw,int min,int max){if(!(raw instanceof Number value)||!value.toString().matches("0|[1-9][0-9]*"))throw invalid();int parsed=Integer.parseInt(value.toString());if(parsed<min||parsed>max)throw invalid();return parsed;}
}
