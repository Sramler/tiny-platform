package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Registers product contracts and carriers only. No role, account or workload authority is granted. */
public final class WorkloadGovernanceConfigurationMigration implements CustomTaskChange {
    static final String ID="521-workload-governance-configuration";
    static final String PREFIX="platform:workload-source:";
    static final String PAGE="/platform/policies";
    static final List<String> OPERATIONS=List.of("read","propose","approve","revoke");
    record Api(String key,String method,String suffix,String operation,String title) {}
    static final List<Api> APIS=List.of(
        new Api("list","GET","","read","查询工作负载授权来源"),
        new Api("workloads","GET","/workloads","read","查询可治理工作负载"),
        new Api("detail","GET","/proposals/{id}","read","查看工作负载授权提案"),
        new Api("propose","POST","/proposals","propose","提交工作负载授权提案"),
        new Api("approve","POST","/proposals/{id}/approve","approve","审批工作负载授权提案"),
        new Api("revoke","POST","/revoke","revoke","撤销工作负载授权来源"));
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            var connection=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(),"Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection,true)));
        }catch(Exception failure){throw new CustomChangeException("Workload configuration refused; roll back transaction",failure);}
    }
    static void migrate(JdbcTemplate jdbc) {
        var head=one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
        long revision=((Number)head.get("revision")).longValue(),next=revision+1;
        var beforeDefinitions=definitions(jdbc);var beforeBindings=bindings(jdbc);
        require(head.get("digest").equals(SchedulingResultDiscardConfigurationMigration.digest(beforeDefinitions,beforeBindings,revision)),"Operation configuration digest drift");
        var parent=one(jdbc.queryForList("SELECT id FROM menu WHERE tenant_id IS NULL AND resource_level='PLATFORM' AND type=1 AND path=? AND enabled=TRUE FOR UPDATE",PAGE));
        long page=((Number)parent.get("id")).longValue();
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?",Long.class,ID)==0,"Receipt collision");
        for(String op:OPERATIONS){
            require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_definition WHERE action=?",Long.class,PREFIX+op)==0,"Operation collision");
            require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=?",Long.class,"workload-source."+op)==0,"Execution point collision");
            require(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id IS NULL AND permission_code=?",Long.class,PREFIX+op)==0,"Permission collision");
        }
        var attributes=new ArrayList<Map<String,String>>();
        attributes.add(Map.of("namespace","SUBJECT","name","id","type","TEXT"));
        for(String name:List.of("id","principalId","generation","targetAction","targetResourceType","targetScopeType","targetScopeId"))
            attributes.add(Map.of("namespace","RESOURCE","name",name,"type",name.equals("generation")?"INTEGER":"TEXT"));
        var permissions=new HashMap<String,Long>();
        for(String op:OPERATIONS){
            jdbc.update("INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision) VALUES(?,'workload-source',?,FALSE,?)",PREFIX+op,JSON.writeValueAsString(attributes),next);
            jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)","workload-source."+op,PREFIX+op,next);
            jdbc.update("INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,tenant_id) VALUES(?,?,'workload-source',?,'OTHER',TRUE,TRUE,NULL)",PREFIX+op,title(op),op);
            permissions.put(op,jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
        }
        long bindingId=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM api_resource_binding FOR UPDATE",Long.class);
        var endpointIds=new HashMap<String,Long>();
        for(var api:APIS){
            String route="/platform/workload-sources"+api.suffix(),point="workload-source."+api.operation();
            require(jdbc.queryForObject("SELECT COUNT(*) FROM api_resource_binding WHERE http_method=? AND route_template=?",Long.class,api.method(),route)==0,"HTTP route collision");
            jdbc.update("INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission) VALUES(?,'WorkloadSourceGovernance',?,?,?,?,?,?,'PLATFORM','SCOPE_ONLY')",++bindingId,api.method(),route,route.contains("{id}")?"{\"id\":\"UUID\"}":"{}",point,point,route.contains("{id}")?"{id}":"workload-sources");
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,requirements_revision,enabled) VALUES(NULL,'PLATFORM',?,?,?,?,?,?,1,TRUE)","workload-source-"+api.key()+"-"+api.method().toLowerCase(Locale.ROOT),api.title(),route,route.replace("{id}","{}"),api.method(),permissions.get(api.operation()));
            long endpoint=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);endpointIds.put(api.key(),endpoint);
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(NULL,?,0,0,?,FALSE)",endpoint,permissions.get(api.operation()));
        }
        long tab=createUi(jdbc,page,null,"workload-sources-tab","工作负载授权来源","TAB",permissions.get("read"));
        for(var api:APIS)if(api.operation().equals("read"))dependency(jdbc,tab,endpointIds.get(api.key()),api);
        for(String op:List.of("propose","approve","revoke")){
            long button=createUi(jdbc,page,tab,"workload-source-"+op,title(op),"UI_ACTION",permissions.get(op));
            for(var api:APIS)if(api.operation().equals(op))dependency(jdbc,button,endpointIds.get(api.key()),api);
        }
        jdbc.update("UPDATE operation_definition SET revision=?",next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?",next);
        var afterDefinitions=definitions(jdbc);var afterBindings=bindings(jdbc);
        String digest=SchedulingResultDiscardConfigurationMigration.digest(afterDefinitions,afterBindings,next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",next,digest,revision,head.get("digest"))==1,"Configuration head conflict");
        jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',NULL,'PLATFORM',NULL,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",ID);
        String receipt=JSON.writeValueAsString(Map.of("beforeHead",head,"afterRevision",next,"afterDigest",digest,"definitionsBefore",beforeDefinitions,"bindingsBefore",beforeBindings,"registeredApiIds",endpointIds,"registeredTabId",tab,"grantsCreated",0,"sourcesActivated",0));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,receipt,JdbcOperationConfiguration.sha(receipt));
    }
    private static long createUi(JdbcTemplate jdbc,long page,Long parent,String key,String title,String kind,long permission){
        require(jdbc.queryForObject("SELECT COUNT(*) FROM ui_action WHERE tenant_id IS NULL AND (name=? OR (page_path=? AND action_key=?))",Long.class,key,PAGE,key)==0,"UI carrier collision");
        jdbc.update("INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,parent_menu_id,parent_ui_action_id,sort,enabled,presentation_kind,dependency_revision,dependency_declared,requirements_revision,required_permission_id) VALUES(NULL,'PLATFORM',?,?,?,?,?,?,100,TRUE,?,1,TRUE,1,?)",key,title,key,PAGE,page,parent,kind,permission);
        long id=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        jdbc.update("INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated) VALUES(NULL,?,0,0,?,FALSE)",id,permission);return id;
    }
    private static void dependency(JdbcTemplate jdbc,long ui,long endpoint,Api api){jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED',?,'CURRENT_ACTION',?,?)",ui,endpoint,api.operation().equals("read")?"AUXILIARY_READ":"EXECUTE",PREFIX+api.operation(),"workload-source."+api.operation());}
    private static String title(String op){return switch(op){case "read"->"查看工作负载授权来源";case "propose"->"提议工作负载授权来源";case "approve"->"审批工作负载授权来源";default->"撤销工作负载授权来源";};}
    private static List<Map<String,Object>> definitions(JdbcTemplate jdbc){return jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE");}
    private static List<Map<String,Object>> bindings(JdbcTemplate jdbc){return jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE");}
    private static Map<String,Object> one(List<Map<String,Object>> rows){require(rows.size()==1,"Expected unique configuration row");return rows.getFirst();}
    private static void require(boolean valid,String reason){if(!valid)throw new IllegalStateException(reason);}
    @Override public String getConfirmationMessage(){return "Workload governance contracts registered without authority grants";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
