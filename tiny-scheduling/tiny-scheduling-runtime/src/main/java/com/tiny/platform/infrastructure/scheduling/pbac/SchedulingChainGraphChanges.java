package com.tiny.platform.infrastructure.scheduling.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import java.util.*;
import tools.jackson.databind.JsonNode;

/** A complete graph replacement authorizes the actual mutations, including editor boundaries. */
public final class SchedulingChainGraphChanges {
    private SchedulingChainGraphChanges() {}
    public record NodeChange(String verb,String code,SchedulingChainGraph.Node current,SchedulingChainGraph.Node proposed) {}
    public record StoredEdge(String type,String from,String to,String condition) {}
    public record EdgeChange(String verb,String key,StoredEdge current,StoredEdge proposed) {}
    public record Plan(List<NodeChange> nodes,List<EdgeChange> edges) {
        public Plan { nodes=List.copyOf(nodes);edges=List.copyOf(edges); }
        public Set<String> actions(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,boolean platform,String versionVerb) {
            var result=new LinkedHashSet<String>();result.add(((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((versionVerb))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
            nodes.forEach(change->result.add(((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf(("node")) + "|" + String.valueOf((change.verb()))){case "false|edge|delete" -> Set.of("tenant.scheduling.chain-edge.delete"); case "false|edge|update" -> Set.of("tenant.scheduling.chain-edge.update"); case "false|edge|create" -> Set.of("tenant.scheduling.chain-edge.create"); case "false|node|delete" -> Set.of("tenant.scheduling.chain-node.delete"); case "false|node|update" -> Set.of("tenant.scheduling.chain-node.update"); case "false|node|create" -> Set.of("tenant.scheduling.chain-node.create"); case "false|viewport|update" -> Set.of("tenant.scheduling.chain-viewport.update"); case "true|edge|delete" -> Set.of("platform.scheduling.chain-edge.delete"); case "true|edge|update" -> Set.of("platform.scheduling.chain-edge.update"); case "true|edge|create" -> Set.of("platform.scheduling.chain-edge.create"); case "true|node|delete" -> Set.of("platform.scheduling.chain-node.delete"); case "true|node|update" -> Set.of("platform.scheduling.chain-node.update"); case "true|node|create" -> Set.of("platform.scheduling.chain-node.create"); case "true|viewport|update" -> Set.of("platform.scheduling.chain-viewport.update"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())));
            edges.forEach(change->result.add(((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf(("edge")) + "|" + String.valueOf((change.verb()))){case "false|edge|delete" -> Set.of("tenant.scheduling.chain-edge.delete"); case "false|edge|update" -> Set.of("tenant.scheduling.chain-edge.update"); case "false|edge|create" -> Set.of("tenant.scheduling.chain-edge.create"); case "false|node|delete" -> Set.of("tenant.scheduling.chain-node.delete"); case "false|node|update" -> Set.of("tenant.scheduling.chain-node.update"); case "false|node|create" -> Set.of("tenant.scheduling.chain-node.create"); case "false|viewport|update" -> Set.of("tenant.scheduling.chain-viewport.update"); case "true|edge|delete" -> Set.of("platform.scheduling.chain-edge.delete"); case "true|edge|update" -> Set.of("platform.scheduling.chain-edge.update"); case "true|edge|create" -> Set.of("platform.scheduling.chain-edge.create"); case "true|node|delete" -> Set.of("platform.scheduling.chain-node.delete"); case "true|node|update" -> Set.of("platform.scheduling.chain-node.update"); case "true|node|create" -> Set.of("platform.scheduling.chain-node.create"); case "true|viewport|update" -> Set.of("platform.scheduling.chain-viewport.update"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())));
            return Collections.unmodifiableSet(result);
        }
    }
    public static Plan between(SchedulingChainGraph current,SchedulingChainGraph proposed) {
        var before=nodes(current);var after=nodes(proposed);var nodeChanges=new ArrayList<NodeChange>();
        for(String code:keys(before,after)){var a=before.get(code);var b=after.get(code);if(!Objects.equals(a,b))nodeChanges.add(new NodeChange(verb(a,b),code,a,b));}
        var oldEdges=edges(current);var newEdges=edges(proposed);var edgeChanges=new ArrayList<EdgeChange>();
        for(String key:keys(oldEdges,newEdges)){var a=oldEdges.get(key);var b=newEdges.get(key);if(!Objects.equals(a,b))edgeChanges.add(new EdgeChange(verb(a,b),key,a,b));}
        return new Plan(nodeChanges,edgeChanges);
    }
    public static Map<String,SchedulingChainGraph.Node> nodes(SchedulingChainGraph graph) {
        var result=new LinkedHashMap<String,SchedulingChainGraph.Node>();if(graph==null)return result;
        for(var node:graph.nodes())if(result.put(node.nodeCode(),node)!=null)throw new IllegalArgumentException("Ambiguous graph node");
        JsonNode flow=graph.definitionDocument().get("controlFlow");
        for(String boundary:List.of("start","end"))if(flow.get(boundary)!=null&&!flow.get(boundary).isNull()){
            String type=boundary.toUpperCase(Locale.ROOT),code="__chain_"+boundary+"__";
            var node=new SchedulingChainGraph.Node(code,type,null,null,type,null,null,null,null,flow.get(boundary).toString(),null);
            if(result.put(code,node)!=null)throw new IllegalArgumentException("Ambiguous graph boundary");
        }
        return Collections.unmodifiableMap(result);
    }
    public static Map<String,StoredEdge> edges(SchedulingChainGraph graph) {
        var result=new LinkedHashMap<String,StoredEdge>();if(graph==null)return result;
        for(var edge:graph.edges())put(result,new StoredEdge("TASK",edge.fromNodeCode(),edge.toNodeCode(),edge.condition()));
        for(JsonNode edge:graph.definitionDocument().get("controlFlow").get("edges"))put(result,new StoredEdge("CONTROL",edge.get("fromNodeCode").stringValue(),edge.get("toNodeCode").stringValue(),null));
        return Collections.unmodifiableMap(result);
    }
    private static void put(Map<String,StoredEdge> edges,StoredEdge edge){String key=edge.from()+":"+edge.to();if(edges.put(key,edge)!=null)throw new IllegalArgumentException("Ambiguous graph edge identity");}
    private static <T>Set<String> keys(Map<String,T> a,Map<String,T> b){var keys=new TreeSet<>(a.keySet());keys.addAll(b.keySet());return keys;}
    private static String verb(Object before,Object after){return before==null?"create":after==null?"delete":"update";}
}
