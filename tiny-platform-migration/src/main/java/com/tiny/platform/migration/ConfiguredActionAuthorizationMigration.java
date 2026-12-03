package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.sql.Connection;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Forward configuration conversion; never creates a role grant, source or account. */
public final class ConfiguredActionAuthorizationMigration implements CustomTaskChange {
    static final String ID = "508-configured-action-authorization";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    record Edit(String route, String point, String action, String ownerKey, String readAction, String title) {}
    static final List<Edit> EDITS = List.of(
        new Edit("/sys/menus/{id}", "menu.carrier.edit-read", "access:menu:update", "menu-edit", null, "读取目录或页面编辑内容"),
        new Edit("/sys/ui-actions/{id}", "ui-action.edit-read", "access:ui-action:edit", "ui-action-edit", "access:ui-action:view", "读取页签或按钮编辑内容"),
        new Edit("/sys/api-endpoints/{id}", "api-endpoint.edit-read", "access:api-endpoint:edit", "api-endpoint-edit", "access:api-endpoint:view", "读取后端接口编辑内容"),
        new Edit("/platform/identities/{id}", "identity.global.edit-read", "platform:identity:update", "identity-edit", "platform:identity:read", "读取账号编辑内容"),
        new Edit("/sys/tenants/{id}", "platform-tenant.profile.edit-read", "platform:tenant:profile:update", "tenant-edit", "platform:tenant:view", "读取租户编辑内容")
    );

    @Override public void execute(Database database) throws CustomChangeException {
        try {
            Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            if (connection.getAutoCommit()) throw new IllegalStateException("Transactional migration required");
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            one(jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"));
            var head = one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
            long revision = number(head, "revision");
            String beforeDigest = digest(jdbc, revision);
            if (!beforeDigest.equals(head.get("digest"))) throw new IllegalStateException("Operation configuration drift");
            var receipt = new LinkedHashMap<String,Object>();
            receipt.put("migration", ID);
            receipt.put("deployment", jdbc.queryForMap("SELECT DATABASE() databaseName,@@server_uuid serverUuid"));
            receipt.put("beforeRevision", revision); receipt.put("beforeDigest", beforeDigest);
            var changes = new ArrayList<Map<String,Object>>();
            var owners = new TreeSet<Long>();
            for (Edit edit : EDITS) convertEdit(jdbc, edit, revision, changes, owners);
            convertCommands(jdbc, changes, owners);
            long next = Math.addExact(revision, 1);
            for (String table : List.of("operation_definition", "operation_execution_binding"))
                jdbc.update("UPDATE " + table + " SET revision=?", next);
            String afterDigest = digest(jdbc, next);
            require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?", next, afterDigest, revision, beforeDigest) == 1, "Configuration head changed");
            for (long owner : owners) jdbc.update("UPDATE ui_action SET dependency_revision=dependency_revision+1 WHERE id=?", owner);
            var scopes = jdbc.queryForList("SELECT DISTINCT tenant_id,resource_level FROM api_endpoint WHERE uri LIKE '%/edit' AND name LIKE 'action-edit-read-%'");
            for (var scope : scopes) jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()", scope.get("tenant_id"), scope.get("resource_level"), scope.get("tenant_id"), ID);
            receipt.put("revision", next); receipt.put("digest", afterDigest); receipt.put("changes", changes);
            String document = JSON.writeValueAsString(receipt);
            jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)", ID, document, JdbcOperationConfiguration.sha(document));
        } catch (Exception failure) { throw new CustomChangeException("Configured action authorization conversion refused; transaction must roll back", failure); }
    }

    private static void convertEdit(JdbcTemplate jdbc, Edit edit, long revision, List<Map<String,Object>> changes, Set<Long> owners) {
        var binding = one(jdbc.queryForList("SELECT * FROM api_resource_binding WHERE http_method='PUT' AND BINARY REGEXP_REPLACE(route_template,'[{][^}]+[}]','{}')=BINARY ? FOR UPDATE", shape(edit.route)));
        String originalPoint = (String) binding.get("platform_execution_point");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=? AND action=? AND revision=?", Integer.class, originalPoint, edit.action, revision) == 1, "Unexpected edit execution mapping");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=?", Integer.class, edit.point) == 0, "Edit read point already configured");
        jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)", edit.point, edit.action, revision);
        long bindingId = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM api_resource_binding", Long.class);
        jdbc.update("INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission) VALUES(?,?,'GET',?,?,?,?,?,?,?)", bindingId, binding.get("binding_id"), binding.get("route_template") + "/edit", binding.get("variable_types"), edit.point, edit.point, binding.get("resource_expression"), binding.get("scope"), binding.get("credential_admission"));
        var endpoints = jdbc.queryForList("SELECT * FROM api_endpoint WHERE method='PUT' AND BINARY uri_shape=BINARY ? ORDER BY id FOR UPDATE", shape(edit.route));
        require(!endpoints.isEmpty(), "Edit endpoint absent");
        for (var old : endpoints) {
            long oldId = number(old,"id"); Object tenant = old.get("tenant_id"), scope = old.get("resource_level");
            var permission = one(jdbc.queryForList("SELECT id FROM permission WHERE BINARY permission_code=BINARY ? AND tenant_id <=> ? AND enabled=TRUE", edit.action, tenant));
            long permissionId = number(permission,"id");
            String path = old.get("uri") + "/edit", name = "action-edit-read-" + oldId;
            require(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id <=> ? AND (name=? OR (method='GET' AND BINARY uri_shape=BINARY ?))", Integer.class, tenant, name, shape(path)) == 0, "Edit read resource collision");
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,enabled) VALUES(?,?,?,?,?,?,'GET',?,?)", tenant, scope, name, edit.title, path, shape(path), permissionId, old.get("enabled"));
            long newId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,0,?,FALSE)", tenant,newId,permissionId);
            // Only the verified identity save endpoint had an obsolete read+update conjunction.
            if (edit.point.equals("identity.global.edit-read")) removeReadConjunction(jdbc,"api_endpoint",oldId,edit.readAction,edit.action,changes);
            var editOwners = jdbc.queryForList("SELECT DISTINCT u.id FROM ui_action u JOIN ui_action_api_dependency d ON d.ui_action_id=u.id WHERE d.api_endpoint_id=? AND BINARY u.action_key=BINARY ? AND u.tenant_id <=> ? AND BINARY u.resource_level=BINARY ? FOR UPDATE", oldId,edit.ownerKey,tenant,scope);
            for (var owner : editOwners) {
                long ownerId=number(owner,"id");
                var required=jdbc.queryForList("SELECT r.*,p.permission_code FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.ui_action_id=? ORDER BY r.id FOR UPDATE",ownerId);
                require(ApiDependencySemanticsMigration.mandatoryPositiveActions(required).contains(edit.action),"Edit action must remain mandatory");
                if (edit.ownerKey.equals("ui-action-edit") || edit.ownerKey.equals("api-endpoint-edit"))
                    removeReadConjunction(jdbc,"ui_action",ownerId,edit.readAction,edit.action,changes);
                var previous=jdbc.queryForList("SELECT d.* FROM ui_action_api_dependency d JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE d.ui_action_id=? AND a.method='GET' AND BINARY a.uri_shape=BINARY ? FOR UPDATE",ownerId,shape(edit.route));
                require(previous.size()<=1,"Ambiguous edit read relation");
                if(!previous.isEmpty()) {
                    var edge=previous.getFirst(); require("REQUIRED".equals(edge.get("dependency_usage")) && "AUXILIARY_READ".equals(edge.get("dependency_purpose")),"Unreviewed relation usage");
                    require(edit.readAction!=null && edit.readAction.equals(edge.get("business_action")),"Unreviewed read action");
                    jdbc.update("DELETE FROM ui_action_api_dependency WHERE ui_action_id=? AND api_endpoint_id=?",ownerId,edge.get("api_endpoint_id"));
                }
                jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED','AUXILIARY_READ','CURRENT_ACTION',?,?)",ownerId,newId,edit.action,edit.point);
                owners.add(ownerId);
                changes.add(Map.of("ownerId",ownerId,"previousReadRelations",previous,"newReadEndpointId",newId,"action",edit.action,"executionPoint",edit.point));
            }
            changes.add(Map.of("savedEndpointId",oldId,"newReadEndpointId",newId,"route",path,"executionPoint",edit.point,"action",edit.action));
        }
    }

    /** Only the exact old single-group positive read+edit expression is redundant. Custom expressions abort. */
    private static void removeReadConjunction(JdbcTemplate jdbc,String table,long id,String read,String edit,List<Map<String,Object>> changes) {
        var rows=jdbc.queryForList("SELECT r.*,p.permission_code FROM "+table+"_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r."+table+"_id=? ORDER BY r.id FOR UPDATE",id);
        if(rows.stream().noneMatch(row->read.equals(row.get("permission_code"))))return;
        require(isReadEditConjunction(rows,read,edit),"Custom access expression requires separate review");
        var removed=rows.stream().filter(row->read.equals(row.get("permission_code"))).findFirst().orElseThrow();
        require(jdbc.update("DELETE FROM "+table+"_permission_requirement WHERE id=?",removed.get("id"))==1,"Requirement changed");
        var retained=rows.stream().filter(row->edit.equals(row.get("permission_code"))).findFirst().orElseThrow();
        jdbc.update("UPDATE "+table+" SET required_permission_id=?,requirements_revision=requirements_revision+1 WHERE id=?",retained.get("permission_id"),id);
        changes.add(Map.of("kind",table,"id",id,"previousRequirements",rows,"retainedAction",edit));
    }
    static boolean isReadEditConjunction(List<Map<String,Object>> rows,String read,String edit) {
        return rows.size()==2 && rows.stream().noneMatch(row->flag(row.get("negated")))
            && Objects.equals(rows.get(0).get("requirement_group"),rows.get(1).get("requirement_group"))
            && rows.stream().map(row->row.get("permission_code")).collect(java.util.stream.Collectors.toSet()).equals(Set.of(read,edit));
    }
    private static void convertCommands(JdbcTemplate jdbc,List<Map<String,Object>> changes,Set<Long> owners) {
        var binding=one(jdbc.queryForList("SELECT * FROM api_resource_binding WHERE http_method='POST' AND route_template='/scheduling/execution-log/{log}/control' FOR UPDATE"));
        require("tenant.scheduling.execution.pause".equals(binding.get("tenant_execution_point")) && "platform.scheduling.execution.pause".equals(binding.get("platform_execution_point")),"Unexpected shared command binding");
        for(String command:List.of("pause","resume","terminate")) jdbc.update("INSERT INTO api_resource_execution(binding_row_id,command_key,tenant_execution_point,platform_execution_point) VALUES(?,?,?,?)",binding.get("id"),command.toUpperCase(Locale.ROOT),"tenant.scheduling.execution."+command,"platform.scheduling.execution."+command);
        var rows=jdbc.queryForList("SELECT d.*,u.resource_level,u.action_key,u.tenant_id owner_tenant,a.tenant_id api_tenant,a.resource_level api_scope FROM ui_action_api_dependency d JOIN ui_action u ON u.id=d.ui_action_id JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE a.method='POST' AND a.uri_shape='/scheduling/execution-log/{}/control' ORDER BY u.id FOR UPDATE");
        for(var row:rows) {
            String key=row.get("action_key").toString(); String command=key.substring(key.lastIndexOf('-')+1);
            require(Set.of("execution-pause","execution-resume","execution-terminate","scheduling-execution-pause","scheduling-execution-resume","scheduling-execution-terminate").contains(key),"Unreviewed command owner");
            require(Objects.equals(row.get("owner_tenant"),row.get("api_tenant")) && Objects.equals(row.get("resource_level"),row.get("api_scope")),"Command relation scope mismatch");
            boolean platform="PLATFORM".equals(row.get("resource_level")); String action=(platform?"platform:":"")+"scheduling:execution:"+command;
            String point=(platform?"platform":"tenant")+".scheduling.execution."+command;
            require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding e JOIN operation_configuration_head h ON h.id=1 AND h.enabled=TRUE AND h.revision=e.revision WHERE e.execution_point=? AND BINARY e.action=BINARY ?",Integer.class,point,action)==1,"Command execution mapping drift");
            var requirements=jdbc.queryForList("SELECT r.requirement_group,r.negated,p.permission_code FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.ui_action_id=?",row.get("ui_action_id"));
            require(ApiDependencySemanticsMigration.mandatoryPositiveActions(requirements).contains(action),"Actual command action is not mandatory");
            require("REQUIRED".equals(row.get("dependency_usage")) && "EXECUTE".equals(row.get("dependency_purpose")),"Unreviewed shared API usage");
            jdbc.update("UPDATE ui_action_api_dependency SET authorization_relation='CURRENT_ACTION',business_action=?,execution_point=? WHERE ui_action_id=? AND api_endpoint_id=?",action,point,row.get("ui_action_id"),row.get("api_endpoint_id"));
            changes.add(Map.of("previousCommandRelation",row,"action",action,"executionPoint",point)); owners.add(number(row,"ui_action_id"));
        }
    }
    static String digest(JdbcTemplate jdbc,long revision) {
        var text=new StringBuilder();
        for(var row:jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE")) {
            require(number(row,"revision")==revision,"Definition revision mismatch");
            var attributes=new TreeMap<String,Map<String,String>>();
            for(var attr:JSON.readTree((String)row.get("attribute_document"))) {
                var value=new LinkedHashMap<String,String>();for(String key:List.of("namespace","name","type"))value.put(key,attr.path(key).asText());
                attributes.put(value.get("namespace")+"."+value.get("name"),value);
            }
            text.append(row.get("action")).append('\t').append(row.get("resource_type")).append('\t').append(revision).append('\t').append(flag(row.get("tenant_template_allowed"))).append('\t').append(JSON.writeValueAsString(attributes.values()));
            if(row.get("field_capabilities_document")!=null)text.append('\t').append(JdbcOperationConfiguration.fields(JSON.readValue(row.get("field_capabilities_document").toString(),FieldAccess.Capabilities.class)));
            text.append('\n');
        }
        for(var row:jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE")) {
            require(number(row,"revision")==revision,"Binding revision mismatch");text.append(row.get("execution_point")).append('\t').append(row.get("action")).append('\t').append(revision).append('\n');
        }
        return JdbcOperationConfiguration.sha(text.toString());
    }
    static String shape(String path){return path.replaceAll("\\{[^{}]+}","{}");}
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()!=0;}
    private static long number(Map<String,Object> row,String field){return ((Number)row.get(field)).longValue();}
    private static Map<String,Object> one(List<Map<String,Object>> rows){require(rows.size()==1,"Unique configuration row required");return rows.getFirst();}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalStateException(message);}
    @Override public String getConfirmationMessage(){return "Shared edit authorization and explicit API command selection converted without grant changes";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
