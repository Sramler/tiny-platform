package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainVersion;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Relation tables are authoritative. controlFlow is only a wire projection for the editor. */
@Service
public class ChainStorageService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public ChainStorageService(JdbcTemplate jdbc, ObjectMapper mapper) { this.jdbc=jdbc; this.mapper=mapper; }

    private ObjectNode root(String json) {
        var value=mapper.readTree(json==null || json.isBlank()?"{}":json);
        if (!(value instanceof ObjectNode object)) throw SchedulingExceptions.validation("编排定义必须是 JSON 对象");
        return object;
    }

    public SchedulingChainVersion hydrate(SchedulingChainVersion version, String userId) {
        var result=root(version.getStoredDefinition());
        // An incoming definition is still being validated in the owning transaction.
        if (result.has("controlFlow")) return version;
        var flow=mapper.createObjectNode().put("version",1);
        var links=mapper.createArrayNode();
        jdbc.query("SELECT node_type,meta FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_type IN ('START','END')",
            rs -> { flow.set("START".equals(rs.getString(1))?"start":"end",mapper.readTree(rs.getString(2))); },version.getId(),version.getTenantId());
        jdbc.query("SELECT from_node_code,to_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND edge_type='CONTROL' ORDER BY id",
            rs -> { links.add(mapper.createObjectNode().put("fromNodeCode",rs.getString(1)).put("toNodeCode",rs.getString(2))); },version.getId(),version.getTenantId());
        if (flow.has("start")) { flow.set("edges",links); result.set("controlFlow",flow); }
        version.setProjectedDefinition(mapper.writeValueAsString(result));
        if(userId!=null && !userId.isBlank()) {
            var views=jdbc.queryForList("SELECT viewport FROM scheduling_chain_viewport WHERE chain_version_id=? AND tenant_id <=> ? AND user_id IN (?, '') ORDER BY (user_id='') LIMIT 1",
                String.class,version.getId(),version.getTenantId(),userId);
            version.setViewport(views.isEmpty()?null:views.getFirst());
        }
        return version;
    }

    /** Called only inside the owning version transaction, after graph validation. */
    public void store(SchedulingChainVersion version) {
        var result=root(version.getDefinition());
        var flow=result.path("controlFlow");
        if(flow.isObject()) {
            jdbc.update("DELETE FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND edge_type='CONTROL'",version.getId(),version.getTenantId());
            jdbc.update("DELETE FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_type IN ('START','END')",version.getId(),version.getTenantId());
            for(String kind:new String[]{"start","end"}) {
                if(!flow.path(kind).isObject()) continue;
                jdbc.update("INSERT INTO scheduling_chain_node (chain_version_id,tenant_id,node_code,node_type,task_id,name,meta,created_at) VALUES (?,?,?,?,NULL,?,?,NOW())",
                    version.getId(),version.getTenantId(),"__chain_"+kind+"__",kind.toUpperCase(java.util.Locale.ROOT),"start".equals(kind)?"开始":"结束",mapper.writeValueAsString(flow.path(kind)));
            }
            for(var link:flow.path("edges")) jdbc.update("INSERT INTO scheduling_chain_edge (chain_version_id,tenant_id,from_node_code,to_node_code,edge_type,created_at) VALUES (?,?,?,?,'CONTROL',NOW())",
                version.getId(),version.getTenantId(),link.path("fromNodeCode").asString(),link.path("toNodeCode").asString());
        } else {
            // New versions created through the basic version form still start with one control node.
            jdbc.update("INSERT INTO scheduling_chain_node (chain_version_id,tenant_id,node_code,node_type,task_id,name,meta,created_at) SELECT ?,?,'__chain_start__','START',NULL,'开始',JSON_OBJECT('x',40,'y',160),NOW() WHERE NOT EXISTS (SELECT 1 FROM scheduling_chain_node WHERE chain_version_id=? AND node_type='START')",
                version.getId(),version.getTenantId(),version.getId());
        }
        result.remove("controlFlow"); result.remove("viewport"); result.remove("boundaries");
        version.setDefinition(mapper.writeValueAsString(result));
    }

    public void saveViewport(SchedulingChainVersion version,String userId,String json) {
        if(userId==null || userId.isBlank()) throw SchedulingExceptions.operationNotAllowed("视口保存需要登录用户");
        var view=root(json);
        for(String key:new String[]{"x","y","scale"}) if(!view.path(key).isNumber() || !Double.isFinite(view.path(key).asDouble()))
            throw SchedulingExceptions.validation("视口坐标无效");
        if(view.path("scale").asDouble()<=0 || view.path("scale").asDouble()>100) throw SchedulingExceptions.validation("视口缩放无效");
        var clean=mapper.createObjectNode().put("x",view.path("x").asDouble()).put("y",view.path("y").asDouble()).put("scale",view.path("scale").asDouble());
        jdbc.update("INSERT INTO scheduling_chain_viewport (tenant_id,user_id,chain_version_id,viewport) VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE viewport=VALUES(viewport),updated_at=NOW()",
            version.getTenantId(),userId,version.getId(),mapper.writeValueAsString(clean));
    }

    public void deleteVersion(SchedulingChainVersion version) {
        jdbc.update("DELETE FROM scheduling_chain_viewport WHERE chain_version_id=? AND tenant_id <=> ?",version.getId(),version.getTenantId());
        jdbc.update("DELETE FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND edge_type='CONTROL'",version.getId(),version.getTenantId());
        jdbc.update("DELETE FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_type IN ('START','END')",version.getId(),version.getTenantId());
    }
}
