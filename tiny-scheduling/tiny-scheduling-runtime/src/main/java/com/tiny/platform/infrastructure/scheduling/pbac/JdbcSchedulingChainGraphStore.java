package com.tiny.platform.infrastructure.scheduling.pbac;

import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;

/** Package-private relation storage. The native command owns authorization and all outer locks. */
final class JdbcSchedulingChainGraphStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder()
        .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(262144).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    record Snapshot(SchedulingChainGraph graph,Map<String,String> nodeIds,Map<String,String> edgeIds) {
        Snapshot { nodeIds=Map.copyOf(nodeIds);edgeIds=Map.copyOf(edgeIds); }
    }
    JdbcSchedulingChainGraphStore(JdbcTemplate jdbc){this.jdbc=Objects.requireNonNull(jdbc);}
    Snapshot read(String versionId,Long tenant,String storedDefinition){
        transaction();
        long allNodes=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_node WHERE chain_version_id=?",Long.class,versionId);
        long allEdges=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_edge WHERE chain_version_id=?",Long.class,versionId);
        var nodeBudget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(override_params),0)+COALESCE(OCTET_LENGTH(control_config),0)+COALESCE(OCTET_LENGTH(meta),0)+COALESCE(OCTET_LENGTH(node_code),0)+COALESCE(OCTET_LENGTH(name),0)+COALESCE(OCTET_LENGTH(parallel_group),0)),0) bytes FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ?",versionId,tenant);
        var edgeBudget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(`condition`),0)+COALESCE(OCTET_LENGTH(from_node_code),0)+COALESCE(OCTET_LENGTH(to_node_code),0)),0) bytes FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ?",versionId,tenant);
        if(allNodes>514||allEdges>5120||allNodes!=number(nodeBudget.get("n"))||allEdges!=number(edgeBudget.get("n"))||bytes(storedDefinition)+number(nodeBudget.get("bytes"))+number(edgeBudget.get("bytes"))>262144)throw new AccessDeniedException("Graph relation scope or body budget is invalid");
        var definition=object(storedDefinition);SchedulingChainGraph.exact(definition,Set.of("editor"));
        var flow=json.createObjectNode().put("version",1).putNull("end");var controlEdges=json.createArrayNode();var nodeArray=json.createArrayNode();var edgeArray=json.createArrayNode();
        var nodeIds=new LinkedHashMap<String,String>();var edgeIds=new LinkedHashMap<String,String>();
        for(var row:jdbc.queryForList("SELECT id,node_code,node_type,task_id,child_version_id,name,override_params,timeout_sec,max_retry,parallel_group,meta,control_config FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",versionId,tenant)){
            String code=text(row.get("node_code")),type=text(row.get("node_type"));if(nodeIds.put(code,text(row.get("id")))!=null)throw new AccessDeniedException("Ambiguous graph node");
            if(Set.of("START","END").contains(type)){String key=type.equals("START")?"start":"end";
                if(!type.equals(text(row.get("name")))||List.of("task_id","child_version_id","override_params","timeout_sec","max_retry","parallel_group","control_config").stream().anyMatch(field->row.get(field)!=null))throw new AccessDeniedException("Boundary row is not normalized");
                if(!code.equals("__chain_"+key+"__")||flow.hasNonNull(key))throw new AccessDeniedException("Ambiguous graph boundary");flow.set(key,object(text(row.get("meta"))));continue;}
            var node=json.createObjectNode();put(node,"nodeCode",code);put(node,"nodeType",type);put(node,"taskId",text(row.get("task_id")));put(node,"childVersionId",text(row.get("child_version_id")));put(node,"name",text(row.get("name")));put(node,"parallelGroup",text(row.get("parallel_group")));
            for(String[] pair:new String[][]{{"overrideParams","override_params"},{"meta","meta"},{"controlConfig","control_config"}})node.set(pair[0],row.get(pair[1])==null?json.nullNode():object(text(row.get(pair[1]))));
            for(String[] pair:new String[][]{{"timeoutSec","timeout_sec"},{"maxRetry","max_retry"}})if(row.get(pair[1])==null)node.putNull(pair[0]);else node.put(pair[0],Math.toIntExact(number(row.get(pair[1]))));nodeArray.add(node);
        }
        for(var row:jdbc.queryForList("SELECT id,edge_type,from_node_code,to_node_code,`condition` FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",versionId,tenant)){
            String from=text(row.get("from_node_code")),to=text(row.get("to_node_code")),type=text(row.get("edge_type"));if(edgeIds.put(from+":"+to,text(row.get("id")))!=null)throw new AccessDeniedException("Ambiguous graph edge");
            var edge=json.createObjectNode().put("fromNodeCode",from).put("toNodeCode",to);
            if(type.equals("CONTROL")){if(row.get("condition")!=null)throw new AccessDeniedException("Control edge cannot carry a condition");controlEdges.add(edge);}
            else if(type.equals("TASK")){edge.set("condition",row.get("condition")==null?json.nullNode():object(text(row.get("condition"))));edgeArray.add(edge);}
            else throw new AccessDeniedException("Unknown graph edge type");
        }
        flow.set("edges",controlEdges);definition.set("controlFlow",flow);var document=json.createObjectNode();document.set("definition",definition);document.set("nodes",nodeArray);document.set("edges",edgeArray);
        return new Snapshot(SchedulingChainGraph.parse(document,false),nodeIds,edgeIds);
    }
    /** Only a freshly calculated, fully authorized plan may be applied; unchanged row IDs survive. */
    void apply(String versionId,Long tenant,Snapshot current,SchedulingChainGraph proposed,SchedulingChainGraphChanges.Plan authorized,LocalDateTime now){
        transaction();if(!SchedulingChainGraphChanges.between(current==null?null:current.graph(),proposed).equals(authorized))throw new IllegalArgumentException("Authorized graph plan does not match current/proposed documents");
        var statements=new ArrayList<Object[]>();
        for(var change:authorized.edges())if(change.verb().equals("delete"))statements.add(new Object[]{current.edgeIds().get(change.key()),versionId,tenant});
        batch("DELETE FROM scheduling_chain_edge WHERE id=? AND chain_version_id=? AND tenant_id <=> ?",statements);
        statements.clear();for(var change:authorized.nodes())if(change.verb().equals("delete"))statements.add(new Object[]{current.nodeIds().get(change.code()),versionId,tenant});
        batch("DELETE FROM scheduling_chain_node WHERE id=? AND chain_version_id=? AND tenant_id <=> ?",statements);
        for(String verb:List.of("create","update")){
            statements.clear();for(var change:authorized.nodes())if(change.verb().equals(verb)){var node=change.proposed();var values=new ArrayList<Object>(Arrays.asList(node.nodeCode(),node.nodeType(),node.taskId(),node.childVersionId(),node.name(),node.overrideParams(),node.timeoutSec(),node.maxRetry(),node.parallelGroup(),node.meta(),node.controlConfig()));
                if(verb.equals("create"))values.addAll(Arrays.asList(versionId,tenant,now));else values.addAll(Arrays.asList(current.nodeIds().get(change.code()),versionId,tenant));statements.add(values.toArray());}
            batch(verb.equals("create")?"INSERT INTO scheduling_chain_node(node_code,node_type,task_id,child_version_id,name,override_params,timeout_sec,max_retry,parallel_group,meta,control_config,chain_version_id,tenant_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)":"UPDATE scheduling_chain_node SET node_code=?,node_type=?,task_id=?,child_version_id=?,name=?,override_params=?,timeout_sec=?,max_retry=?,parallel_group=?,meta=?,control_config=? WHERE id=? AND chain_version_id=? AND tenant_id <=> ?",statements);
            statements.clear();for(var change:authorized.edges())if(change.verb().equals(verb)){var edge=change.proposed();var values=new ArrayList<Object>(Arrays.asList(edge.type(),edge.from(),edge.to(),edge.condition()));if(verb.equals("create"))values.addAll(Arrays.asList(versionId,tenant,now));else values.addAll(Arrays.asList(current.edgeIds().get(change.key()),versionId,tenant));statements.add(values.toArray());}
            batch(verb.equals("create")?"INSERT INTO scheduling_chain_edge(edge_type,from_node_code,to_node_code,`condition`,chain_version_id,tenant_id,created_at) VALUES(?,?,?,?,?,?,?)":"UPDATE scheduling_chain_edge SET edge_type=?,from_node_code=?,to_node_code=?,`condition`=? WHERE id=? AND chain_version_id=? AND tenant_id <=> ?",statements);
        }
    }
    String storedDefinition(SchedulingChainGraph graph){var definition=graph.definitionDocument();definition.remove("controlFlow");return json.writeValueAsString(definition);}
    private void batch(String sql,List<Object[]> values){for(int offset=0;offset<values.size();offset+=128){int[] results=jdbc.batchUpdate(sql,values.subList(offset,Math.min(offset+128,values.size())));for(int result:results)if(result!=1)throw new IllegalStateException("Graph mutation failed its exact row-count fence");}}
    private ObjectNode object(String input){JsonNode value=json.readTree(input);if(!(value instanceof ObjectNode object))throw new AccessDeniedException("Normalized graph object required");return object;}
    private static void put(ObjectNode node,String key,String value){if(value==null)node.putNull(key);else node.put(key,value);}
    private static String text(Object value){return value==null?null:value.toString();}
    private static long number(Object value){return ((Number)value).longValue();}
    private static long bytes(String value){return value==null?0:value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Graph storage requires the native command transaction");}
}
