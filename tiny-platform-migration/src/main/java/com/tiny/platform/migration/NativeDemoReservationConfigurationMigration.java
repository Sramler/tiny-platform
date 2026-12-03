package com.tiny.platform.migration;

import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** New non-executable protocol routes reuse current generation authority; no grants are created. */
public final class NativeDemoReservationConfigurationMigration implements CustomTaskChange {
 static final String ID="526-native-demo-generation-reservation-configuration";
 static final String RESERVE="/demo/export-usage/reserve/generate";
 static final String READ="/demo/export-usage/reserve/generate/{commandId}";
 static final String CANCEL="/demo/export-usage/reservations/generate/{jobId}/cancel";
 public void execute(Database database)throws CustomChangeException{try{var c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();require(!c.getAutoCommit(),"Transactional migration required");migrate(new JdbcTemplate(new SingleConnectionDataSource(c,true)));}catch(Exception e){throw new CustomChangeException("Generation reservation registration refused",e);}}
 static void migrate(JdbcTemplate jdbc){
  require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?",Long.class,ID)==0,"Receipt collision");
  var source=one(jdbc.queryForList("SELECT * FROM api_resource_binding WHERE http_method='POST' AND route_template='/demo/export-usage/prepare/generate' FOR UPDATE"));
  var carriers=jdbc.queryForList("SELECT * FROM api_endpoint WHERE method='POST' AND BINARY uri=BINARY '/demo/export-usage/prepare/generate' AND enabled=TRUE ORDER BY id FOR UPDATE");
  require(!carriers.isEmpty(),"Existing generation carriers required");
  for(String route:List.of(RESERVE,CANCEL,READ)){
   String method=route.equals(READ)?"GET":"POST";
   require(jdbc.queryForObject("SELECT COUNT(*) FROM api_resource_binding WHERE http_method=? AND route_template=?",Long.class,method,route)==0,"Route collision");
   boolean reserve=route.equals(RESERVE);String name=reserve?"demo-generation-reserve-post":route.equals(READ)?"demo-generation-reservation-get":"demo-generation-reservation-cancel-post";
   long binding=jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM api_resource_binding FOR UPDATE",Long.class);
   jdbc.update("INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission) VALUES(?,?,?,?,?,?,?,?,?,?)",binding,reserve?"NativeDemoGenerationReserve":route.equals(READ)?"NativeDemoGenerationReservationRead":"NativeDemoGenerationReservationCancel",method,route,reserve?"{}":route.equals(READ)?"{\"commandId\":\"UUID\"}":"{\"jobId\":\"UUID\"}",source.get("tenant_execution_point"),source.get("platform_execution_point"),reserve?source.get("resource_expression"):route.equals(READ)?"{commandId}":"{jobId}",source.get("scope"),source.get("credential_admission"));
   for(var carrier:carriers){
    Object tenant=carrier.get("tenant_id"),level=carrier.get("resource_level");
    require(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id <=> ? AND (name=? OR (method=? AND uri_shape=?))",Long.class,tenant,name,method,route.replace("{jobId}","{}").replace("{commandId}","{}"))==0,"Carrier collision");
    jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,requirements_revision,enabled) VALUES(?,?,?,?,?,?,?,?,1,TRUE)",tenant,level,name,reserve?"固定示例生成计划":route.equals(READ)?"读取固定生成计划":"取消示例生成计划",route,route.replace("{jobId}","{}").replace("{commandId}","{}"),method,carrier.get("required_permission_id"));
    long api=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
    int requirements=jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) SELECT tenant_id,?,requirement_group,sort_order,permission_id,negated FROM api_endpoint_permission_requirement WHERE api_endpoint_id=?",api,carrier.get("id"));
    require(requirements>0,"Explicit original requirements required");
    var owners=jdbc.queryForList("SELECT ui_action_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point FROM ui_action_api_dependency WHERE api_endpoint_id=? ORDER BY ui_action_id FOR UPDATE",carrier.get("id"));
    require(!owners.isEmpty(),"Original generate owner required");
    for(var owner:owners){
     jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,?,?,?,?,?)",owner.get("ui_action_id"),api,owner.get("dependency_usage"),route.equals(READ)?"AUXILIARY_READ":owner.get("dependency_purpose"),owner.get("authorization_relation"),owner.get("business_action"),owner.get("execution_point"));
     jdbc.update("UPDATE ui_action SET dependency_revision=dependency_revision+1 WHERE id=?",owner.get("ui_action_id"));
    }
    jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,'526-generation-reservation',NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",tenant,level,tenant);
   }
  }
  String receipt=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(Map.of("originalBinding",source,"originalCarriers",carriers,"routes",List.of(RESERVE,CANCEL,READ),"grantsCreated",0,"sourcesActivated",0));
  require(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,receipt,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration.sha(receipt))==1,"Receipt write failed");
 }
 private static Map<String,Object> one(List<Map<String,Object>> rows){require(rows.size()==1,"Unique source binding required");return rows.getFirst();}
 private static void require(boolean condition,String message){if(!condition)throw new IllegalStateException(message);}
 public String getConfirmationMessage(){return "Generation reservation routes registered without grants";}
 public void setUp(){}public void setFileOpener(ResourceAccessor accessor){}public ValidationErrors validate(Database database){return new ValidationErrors();}
}
