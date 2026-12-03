package com.tiny.platform.migration;

import java.sql.*;
import java.util.*;
import java.security.MessageDigest;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reviewed dependency semantics only; no runtime inference, source activation or grants. */
public final class ApiDependencySemanticsMigration implements CustomTaskChange {
    static final String ID="506-reviewed-api-dependency-semantics";
    static final String FILE="/com/tiny/platform/migration/506-api-dependency-classification.json";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    static String table(String kind){return switch(kind){case "MENU"->"menu";case "UI_ACTION"->"ui_action";default->throw new IllegalArgumentException("Unknown owner namespace");};}
    static void validateRow(JsonNode row){
        table(row.path("kind").asText());
        for(String field:List.of("ownerId","apiEndpointId","ownerDependencyRevision","ownerRequirementsRevision","endpointRequirementsRevision"))if(!row.has(field)||!row.path(field).asText().matches("[0-9]+"))throw new IllegalArgumentException("Missing reviewed identity: "+field);
        for(String field:List.of("ownerName","ownerScope","method","uri","oldPurpose","oldAuthorizationRelation","oldBusinessAction","action","executionPoint"))if(row.path(field).asText().isBlank())throw new IllegalArgumentException("Missing reviewed field: "+field);
        if(!row.has("tenantId")||!Set.of("REQUIRED","OPTIONAL_GESTURE").contains(row.path("usage").asText()))throw new IllegalArgumentException("Missing exact scope/usage");
        if(!row.path("retire").asBoolean() && (!Set.of("EXECUTE","AUXILIARY_READ","REFERENCE_QUERY","VALIDATION","REFRESH").contains(row.path("purpose").asText())||!Set.of("CURRENT_ACTION","INDEPENDENT_ACTION").contains(row.path("authorizationRelation").asText())))throw new IllegalArgumentException("Unreviewed semantics");
        if(row.path("retire").asBoolean()){
            var replacements=Map.of("5793:21697","5793:21989","5794:21704","5794:21994","9440:1055","9444:1055","9445:1054","9449:1054");
            var replacement=row.path("replacement");String expected=replacements.get(row.path("ownerId").asText()+":"+row.path("apiEndpointId").asText());
            if(!"UI_ACTION".equals(row.path("kind").asText())||expected==null||!expected.equals(replacement.path("ownerId").asText()+":"+replacement.path("apiEndpointId").asText()))throw new IllegalArgumentException("Unreviewed retirement");
        }
        if(!row.path("sourceEvidence").isArray()||row.path("sourceEvidence").isEmpty())throw new IllegalArgumentException("Source evidence required");
        for(var evidence:row.path("sourceEvidence"))if(evidence.path("path").asText().isBlank()||!evidence.path("sha256").asText().matches("[0-9a-f]{64}")||evidence.path("line").asInt()<1||evidence.path("text").asText().isBlank())throw new IllegalArgumentException("Invalid source evidence");
    }
    @Override public void execute(Database database)throws CustomChangeException{
        try(var input=getClass().getResourceAsStream(FILE)){
            if(input==null)throw new IllegalStateException("Reviewed classification manifest missing");
            byte[] bytes=input.readAllBytes();var manifest=JSON.readTree(bytes);var rows=manifest.path("rows");
            if(!rows.isArray()||rows.isEmpty())throw new IllegalStateException("Empty classification manifest");
            var unique=new HashSet<String>();for(var row:rows){validateRow(row);if(!unique.add(row.path("kind").asText()+":"+row.path("ownerId").asText()+":"+row.path("apiEndpointId").asText()))throw new IllegalStateException("Duplicate reviewed edge");}
            Connection connection=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(connection.getAutoCommit())throw new IllegalStateException("Transactional migration required");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            var identity=jdbc.queryForMap("SELECT DATABASE() db,@@server_uuid server_uuid");
            if(!manifest.path("database").asText().equals(identity.get("db"))||!manifest.path("serverUuid").asText().equals(identity.get("server_uuid")))throw new IllegalStateException("Reviewed deployment identity mismatch");
            // Lock configuration and all reviewed rows before the first mutation.
            var head=jdbc.queryForList("SELECT revision FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR SHARE");
            if(head.size()!=1)throw new IllegalStateException("Active operation configuration required");
            for(var row:rows){
                if(row.path("retire").asBoolean()){var replacement=row.path("replacement");if(!unique.contains(replacement.path("kind").asText()+":"+replacement.path("ownerId").asText()+":"+replacement.path("apiEndpointId").asText()))throw new IllegalStateException("Missing reviewed replacement");}
                verify(jdbc,row);
            }
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var owners=new TreeMap<String,JsonNode>();var scopes=new TreeMap<String,JsonNode>();
            for(var row:rows){
                String t=table(row.path("kind").asText());long owner=row.path("ownerId").asLong(),api=row.path("apiEndpointId").asLong();
                String after=JSON.writeValueAsString(Map.of("retired",row.path("retire").asBoolean(),"purpose",row.path("purpose").asText(),"authorizationRelation",row.path("authorizationRelation").asText(),"businessAction",row.path("action").asText(),"manifestSha256",digest,"sourceEvidence",row.path("sourceEvidence")));
                if(jdbc.update("INSERT INTO api_dependency_semantics_receipt(migration_id,owner_kind,owner_id,api_endpoint_id,before_document,after_document) VALUES(?,?,?,?,?,?)",ID,row.path("kind").asText(),owner,api,row.toString(),after)!=1)throw new IllegalStateException("Receipt insert failed");
                if(row.path("retire").asBoolean()) {
                    if(jdbc.update("DELETE FROM "+t+"_api_dependency WHERE "+t+"_id=? AND api_endpoint_id=?",owner,api)!=1)throw new IllegalStateException("Retired dependency changed");
                } else if(jdbc.update("UPDATE "+t+"_api_dependency SET dependency_purpose=?,authorization_relation=?,business_action=? WHERE "+t+"_id=? AND api_endpoint_id=?",row.path("purpose").asText(),row.path("authorizationRelation").asText(),row.path("action").asText(),owner,api)!=1)throw new IllegalStateException("Dependency changed");
                owners.put(t+":"+owner,row);scopes.put(row.path("ownerScope").asText()+":"+row.path("tenantId").asText(),row);
            }
            for(var row:owners.values())if(jdbc.update("UPDATE "+table(row.path("kind").asText())+" SET dependency_revision=dependency_revision+1 WHERE id=? AND dependency_revision=?",row.path("ownerId").asLong(),row.path("ownerDependencyRevision").asLong())!=1)throw new IllegalStateException("Owner revision drift");
            for(var row:scopes.values()){Long tenant=row.path("tenantId").isNull()?null:row.path("tenantId").asLong();jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",tenant,row.path("ownerScope").asText(),tenant,ID);}
        }catch(Exception error){throw new CustomChangeException("Reviewed dependency migration refused",error);}
    }
    private static void verify(JdbcTemplate jdbc,JsonNode row){
        String t=table(row.path("kind").asText()),name=t.equals("menu")?"name":"action_key",usage=t.equals("menu")?"'REQUIRED'":"d.dependency_usage";
        Long tenant=row.path("tenantId").isNull()?null:row.path("tenantId").asLong();
        String path=t.equals("menu")?"path":"page_path",parent=t.equals("menu")?"parent_id":"parent_menu_id",presentation=t.equals("menu")?"presentation":"presentation_kind";
        var owner=jdbc.queryForList("SELECT "+(t.equals("menu")?"type owner_menu_type,NULL owner_ui_parent,":"NULL owner_menu_type,parent_ui_action_id owner_ui_parent,")+"enabled,dependency_declared,"+path+" owner_path,"+parent+" owner_parent,"+presentation+" owner_presentation FROM "+t+" WHERE id=? FOR UPDATE",row.path("ownerId").asLong());
        if(owner.size()!=1)throw new IllegalStateException("Owner missing");
        var attributes=owner.getFirst();
        Object menuType=attributes.get("owner_menu_type"),uiParent=attributes.get("owner_ui_parent");
        if(!Objects.equals(menuType==null?null:((Number)menuType).longValue(),row.path("ownerMenuType").isNull()?null:row.path("ownerMenuType").asLong())||!Objects.equals(uiParent==null?null:((Number)uiParent).longValue(),row.path("ownerUiParent").isNull()?null:row.path("ownerUiParent").asLong()))throw new IllegalStateException("Owner type or tab parent drift");
        if(flag(attributes.get("enabled"))!=row.path("ownerEnabled").asInt()||flag(attributes.get("dependency_declared"))!=row.path("ownerDeclared").asInt()||!Objects.equals(attributes.get("owner_path"),row.path("ownerPath").isNull()?null:row.path("ownerPath").asText())||!Objects.equals(attributes.get("owner_parent"),row.path("ownerParent").isNull()?null:row.path("ownerParent").asLong())||!Objects.equals(attributes.get("owner_presentation"),row.path("ownerPresentation").asText()))throw new IllegalStateException("Owner mounting drift");
        var matches=jdbc.queryForList("SELECT d.api_endpoint_id FROM "+t+"_api_dependency d JOIN "+t+" o ON o.id=d."+t+"_id JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE o.id=? AND a.id=? AND o.tenant_id <=> ? AND a.tenant_id <=> ? AND BINARY o.resource_level=BINARY ? AND BINARY a.resource_level=BINARY ? AND BINARY o."+name+"=BINARY ? AND o.dependency_revision=? AND o.requirements_revision=? AND a.requirements_revision=? AND a.enabled=? AND BINARY a.method=BINARY ? AND BINARY a.uri=BINARY ? AND BINARY "+usage+"=BINARY ? AND BINARY d.dependency_purpose=BINARY ? AND BINARY d.authorization_relation=BINARY ? AND BINARY d.business_action=BINARY ? FOR UPDATE",row.path("ownerId").asLong(),row.path("apiEndpointId").asLong(),tenant,tenant,row.path("ownerScope").asText(),row.path("ownerScope").asText(),row.path("ownerName").asText(),row.path("ownerDependencyRevision").asLong(),row.path("ownerRequirementsRevision").asLong(),row.path("endpointRequirementsRevision").asLong(),row.path("endpointEnabled").asInt(),row.path("method").asText(),row.path("uri").asText(),row.path("usage").asText(),row.path("oldPurpose").asText(),row.path("oldAuthorizationRelation").asText(),row.path("oldBusinessAction").asText());
        if(matches.size()!=1)throw new IllegalStateException("Reviewed edge identity or semantics drift: "+row.path("ownerId")+"/"+row.path("apiEndpointId"));
        if("CURRENT_ACTION".equals(row.path("authorizationRelation").asText())){
            var requirements=jdbc.queryForList("SELECT r.requirement_group,r.negated,p.permission_code FROM "+t+"_permission_requirement r LEFT JOIN permission p ON p.id=r.permission_id AND p.enabled=TRUE AND p.tenant_id <=> r.tenant_id WHERE r."+t+"_id=? AND r.tenant_id <=> ? ORDER BY r.requirement_group,r.id FOR SHARE",row.path("ownerId").asLong(),tenant);
            if(!mandatoryPositiveActions(requirements).contains(row.path("action").asText()))throw new IllegalStateException("CURRENT_ACTION no longer mandatory in every requirement group");
        }
        var mapping=jdbc.queryForList("SELECT e.execution_point,e.action FROM api_endpoint a JOIN api_resource_binding b ON b.http_method=CONVERT(a.method USING utf8mb4) COLLATE utf8mb4_bin AND BINARY b.http_method=BINARY a.method AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY a.uri_shape AND BINARY b.scope IN(BINARY a.resource_level,BINARY 'PLATFORM_OR_TENANT') JOIN operation_execution_binding e ON e.execution_point=CASE WHEN a.resource_level='PLATFORM' THEN b.platform_execution_point ELSE b.tenant_execution_point END AND BINARY e.execution_point=BINARY CASE WHEN a.resource_level='PLATFORM' THEN b.platform_execution_point ELSE b.tenant_execution_point END JOIN operation_definition f ON f.action=e.action AND BINARY f.action=BINARY e.action AND f.revision=e.revision JOIN operation_configuration_head h ON h.id=1 AND h.enabled=TRUE AND h.revision=f.revision WHERE a.id=? FOR SHARE",row.path("apiEndpointId").asLong());
        if(mapping.size()!=1||!row.path("executionPoint").asText().equals(mapping.getFirst().get("execution_point"))||!row.path("action").asText().equals(mapping.getFirst().get("action")))throw new IllegalStateException("Reviewed execution mapping drift");
    }
    private static int flag(Object value){return Boolean.TRUE.equals(value)?1:value instanceof Number n?n.intValue():0;}
    static Set<String> mandatoryPositiveActions(List<Map<String,Object>> requirements){
        var groups=new HashMap<Object,Set<String>>();
        for(var r:requirements){var group=groups.computeIfAbsent(r.get("requirement_group"),ignored->new HashSet<>());Object negated=r.get("negated");boolean denied=Boolean.TRUE.equals(negated)||negated instanceof Number n&&n.intValue()!=0;if(!denied&&r.get("permission_code") instanceof String action)group.add(action);}
        Set<String> common=null;for(var group:groups.values()){if(common==null)common=new HashSet<>(group);else common.retainAll(group);}return common==null?Set.of():Set.copyOf(common);
    }
    @Override public String getConfirmationMessage(){return "Reviewed API dependency semantics recorded without grant changes";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
