package com.tiny.platform.infrastructure.scheduling.pbac;

import java.nio.charset.StandardCharsets;
import java.util.*;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;
import com.tiny.platform.infrastructure.scheduling.service.ChainControlFlowValidator;

/** Complete typed graph. Tenant, actor, row IDs and optimistic revisions are never graph input. */
public record SchedulingChainGraph(String definition,List<Node> nodes,List<Edge> edges) {
    public record Node(String nodeCode,String nodeType,String taskId,String childVersionId,String name,
                       String overrideParams,Integer timeoutSec,Integer maxRetry,String parallelGroup,String meta,String controlConfig) {}
    public record Edge(String fromNodeCode,String toNodeCode,String condition) {}
    private static final Set<String> NODE_FIELDS=Set.of("nodeCode","nodeType","taskId","childVersionId","name","overrideParams","timeoutSec","maxRetry","parallelGroup","meta","controlConfig");
    private static final ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder()
        .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(262144).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public SchedulingChainGraph { nodes=List.copyOf(nodes);edges=List.copyOf(edges); }
    public static SchedulingChainGraph parse(JsonNode input,boolean publish) {
        exact(input,Set.of("definition","nodes","edges"));
        validateTree(input);
        if(JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8).length>262144)throw new IllegalArgumentException("Graph body exceeds UTF-8 budget");
        JsonNode definition=input.get("definition"),nodeArray=input.get("nodes"),edgeArray=input.get("edges");
        exact(definition,Set.of("editor","controlFlow"));
        String editor=canonical(text(definition.get("editor"),false),64,"editor");
        if(!editor.equals("diagram-js"))throw new IllegalArgumentException("Registered diagram editor required");
        JsonNode flow=definition.get("controlFlow");exact(flow,Set.of("version","start","end","edges"));
        if(!flow.get("version").isIntegralNumber()||!flow.get("version").canConvertToInt()||flow.get("version").intValue()!=1)throw new IllegalArgumentException("Explicit control-flow version required");
        point(flow.get("start"));if(!flow.get("end").isNull())point(flow.get("end"));
        if(!flow.get("edges").isArray()||flow.get("edges").size()>1024)throw new IllegalArgumentException("Control edge budget exceeded");
        for(JsonNode edge:flow.get("edges")){exact(edge,Set.of("fromNodeCode","toNodeCode"));code(text(edge.get("fromNodeCode"),false),true);code(text(edge.get("toNodeCode"),false),true);}
        if(!nodeArray.isArray()||nodeArray.size()>512||!edgeArray.isArray()||edgeArray.size()>4096)throw new IllegalArgumentException("Graph row budget exceeded");
        var nodes=new ArrayList<Node>();var codes=new HashSet<String>();var storageCodes=new HashSet<String>();
        for(JsonNode node:nodeArray){
            exact(node,NODE_FIELDS);String code=code(text(node.get("nodeCode"),false),false),type=text(node.get("nodeType"),false);
            if(!codes.add(code)||!storageCodes.add(code.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("Duplicate node code");
            if(!Set.of("TASK","SUBCHAIN","GATEWAY","JOIN").contains(type))throw new IllegalArgumentException("Registered executable node type required");
            String task=id(node.get("taskId"),true),child=id(node.get("childVersionId"),true);
            if(type.equals("TASK")?(task==null||child!=null):type.equals("SUBCHAIN")?(child==null||task!=null):(task!=null||child!=null))throw new IllegalArgumentException("Exact node reference required");
            String name=canonical(text(node.get("name"),false),128,"name"),group=text(node.get("parallelGroup"),true);if(group!=null)canonical(group,64,"parallelGroup");
            Integer timeout=integer(node.get("timeoutSec"),true),retry=integer(node.get("maxRetry"),true);if(timeout!=null&&(timeout<0||timeout>86400)||retry!=null&&(retry<0||retry>100))throw new IllegalArgumentException("Node execution limit exceeds budget");
            String params=jsonObject(node.get("overrideParams"),true),meta=jsonObject(node.get("meta"),true),control=jsonObject(node.get("controlConfig"),true);
            if(Set.of("GATEWAY","JOIN").contains(type)&&control==null)throw new IllegalArgumentException("Control node configuration required");
            nodes.add(new Node(code,type,task,child,name,params,timeout,retry,group,meta,control));
        }
        var edges=new ArrayList<Edge>();var pairs=new HashSet<String>();
        for(JsonNode edge:edgeArray){exact(edge,Set.of("fromNodeCode","toNodeCode","condition"));String from=code(text(edge.get("fromNodeCode"),false),false),to=code(text(edge.get("toNodeCode"),false),false);
            if(!codes.contains(from)||!codes.contains(to)||!pairs.add(from+":"+to))throw new IllegalArgumentException("Exact unique graph edge required");
            edges.add(new Edge(from,to,jsonObject(edge.get("condition"),true)));
        }
        validateControls(nodes,edges,publish);
        nodes.sort(Comparator.comparing(Node::nodeCode));edges.sort(Comparator.comparing(Edge::fromNodeCode).thenComparing(Edge::toNodeCode));
        var orderedControl=new ArrayList<JsonNode>();flow.get("edges").forEach(orderedControl::add);orderedControl.sort(Comparator.comparing(edge->edge.get("fromNodeCode").stringValue()+":"+edge.get("toNodeCode").stringValue()));var orderedArray=JSON.createArrayNode();orderedControl.forEach(orderedArray::add);((ObjectNode)flow).set("edges",orderedArray);
        String document=JSON.writeValueAsString(canonicalJson(definition));
        ChainControlFlowValidator.validate(document,nodes.stream().map(Node::nodeCode).toList(),edges.stream().map(edge->new ChainControlFlowValidator.Link(edge.fromNodeCode(),edge.toNodeCode())).toList(),publish,JSON);
        return new SchedulingChainGraph(document,nodes,edges);
    }
    private static void validateControls(List<Node> nodes,List<Edge> edges,boolean publish) {
        for(var node:nodes){
            JsonNode config=node.controlConfig()==null?null:JSON.readTree(node.controlConfig());
            if(!node.nodeType().equals("GATEWAY")){
                if(config!=null&&!config.isEmpty())throw new IllegalArgumentException("This node type does not support control configuration");
                continue;
            }
            exact(config,Set.of("defaultTarget","branches"));String fallback=code(text(config.get("defaultTarget"),false),false);
            JsonNode declared=config.get("branches");if(!declared.isArray()||declared.isEmpty()||declared.size()>32)throw new IllegalArgumentException("Gateway requires 1 to 32 branches");
            var branches=new ArrayList<com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.Branch>();
            for(JsonNode branch:declared){
                exact(branch,Set.of("target","priority","status","path","operator","value"));
                String target=code(text(branch.get("target"),false),false),status=text(branch.get("status"),true),operator=text(branch.get("operator"),true);
                int priority=integer(branch.get("priority"),false);var path=new ArrayList<String>();
                if(!branch.get("path").isArray()||branch.get("path").size()>16)throw new IllegalArgumentException("Bounded gateway field path required");
                for(JsonNode field:branch.get("path"))path.add(text(field,false));
                JsonNode value=branch.get("value");if(!(value.isNull()||value.isString()||value.isBoolean()||value.isNumber()))throw new IllegalArgumentException("Gateway value must be a scalar");
                if(path.isEmpty()&&(operator!=null||!value.isNull()))throw new IllegalArgumentException("Status-only branch cannot carry an unused comparison");
                var condition=new com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.Condition(status,path,
                    operator==null?null:com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.Operator.valueOf(operator),JSON.convertValue(value,Object.class));
                branches.add(new com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.Branch(target,priority,condition));
            }
            com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.decide("SUCCESS",Map.of(),branches,fallback);
            if(publish){var targets=new HashSet<String>();targets.add(fallback);branches.forEach(branch->targets.add(branch.target()));
                var outgoing=new HashSet<String>();long inbound=0;for(var edge:edges){if(edge.fromNodeCode().equals(node.nodeCode()))outgoing.add(edge.toNodeCode());if(edge.toNodeCode().equals(node.nodeCode()))inbound++;}
                if(inbound!=1||!targets.equals(outgoing))throw new IllegalArgumentException("Gateway requires one upstream and exact declared outgoing routes");
            }
        }
        if(publish&&edges.stream().anyMatch(edge->edge.condition()!=null))throw new IllegalArgumentException("Task-edge conditions have no execution semantics; use a configured gateway");
    }
    public ObjectNode definitionDocument(){return (ObjectNode)JSON.readTree(definition);}
    public static String id(JsonNode value,boolean nullable){if(nullable&&value!=null&&value.isNull())return null;String result=text(value,false);if(!result.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical string ID required");Long.parseLong(result);return result;}
    public static String revision(JsonNode value){String result=text(value,false);if(!result.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical string revision required");Long.parseLong(result);return result;}
    public static void exact(JsonNode value,Set<String> fields){if(value==null||!value.isObject()||!new HashSet<>(value.propertyNames()).equals(fields))throw new IllegalArgumentException("Exact graph command fields required");}
    private static String text(JsonNode value,boolean nullable){if(nullable&&value!=null&&value.isNull())return null;if(value==null||!value.isString())throw new IllegalArgumentException("Explicit string required");return value.stringValue();}
    private static Integer integer(JsonNode value,boolean nullable){if(nullable&&value.isNull())return null;if(!value.isIntegralNumber()||!value.canConvertToInt())throw new IllegalArgumentException("Explicit bounded integer required");return value.intValue();}
    private static String jsonObject(JsonNode value,boolean nullable){if(nullable&&value.isNull())return null;if(!value.isObject())throw new IllegalArgumentException("Typed JSON object required");return JSON.writeValueAsString(canonicalJson(value));}
    private record JsonEntry(JsonNode value,int depth) {}
    private static void validateTree(JsonNode root){
        var pending=new ArrayDeque<JsonEntry>();pending.add(new JsonEntry(root,0));int visited=0;
        while(!pending.isEmpty()){var entry=pending.removeLast();JsonNode value=entry.value();if(entry.depth()>32||++visited>32768)throw new IllegalArgumentException("Graph JSON complexity budget exceeded");
            if(value.isObject()){for(String key:value.propertyNames()){if(key.length()>1024)throw new IllegalArgumentException("Graph JSON key budget exceeded");pending.add(new JsonEntry(value.get(key),entry.depth()+1));}}
            else if(value.isArray())value.forEach(child->pending.add(new JsonEntry(child,entry.depth()+1)));
            else if(value.isString()){if(value.stringValue().length()>262144)throw new IllegalArgumentException("Graph JSON string budget exceeded");}
            else if(value.isNumber()){if(!Double.isFinite(value.asDouble()))throw new IllegalArgumentException("Finite graph JSON number required");}
            else if(!value.isNull()&&!value.isBoolean())throw new IllegalArgumentException("Registered JSON value type required");
        }
    }
    private static JsonNode canonicalJson(JsonNode value){
        if(value.isObject()){var result=JSON.createObjectNode();var keys=new TreeSet<>(value.propertyNames());for(String key:keys)result.set(key,canonicalJson(value.get(key)));return result;}
        if(value.isArray()){var result=JSON.createArrayNode();value.forEach(element->result.add(canonicalJson(element)));return result;}
        return value;
    }
    private static String canonical(String value,int max,String key){if(value==null||value.isBlank()||value.length()>max||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical "+key+" required");return value;}
    private static String code(String value,boolean boundary){canonical(value,128,"node code");if(!value.matches("[A-Za-z0-9_-]+")||value.toLowerCase(Locale.ROOT).startsWith("__chain_")&&(!boundary||!Set.of("__chain_start__","__chain_end__").contains(value)))throw new IllegalArgumentException("Reserved or invalid node code");return value;}
    private static void point(JsonNode value){exact(value,Set.of("x","y"));for(String key:List.of("x","y")){JsonNode coordinate=value.get(key);if(!coordinate.isNumber()||!Double.isFinite(coordinate.asDouble())||Math.abs(coordinate.asDouble())>10000000)throw new IllegalArgumentException("Bounded graph coordinates required");}}
}
