package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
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

/** Registers an independent recovery operation; grants no role, user or workload authority. */
public final class NativeDemoRetryConfigurationMigration implements CustomTaskChange {
 static final String ID="525-native-demo-retry-configuration";
 static final String ROUTE="/demo/export-usage/generate/{jobId}/retry";
 static String action(boolean platform){return (platform?"platform:":"")+"demo:generation:retry";}
 static String point(boolean platform){return "demo.generation.retry."+(platform?"platform":"tenant");}
 static String attributes(){
  var facts=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
  facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT);
  facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT);
  for(String key:List.of("id","tenantId","revision","dispatchRevision","status","inputHash","productCode"))facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),AttributeSchema.Type.TEXT);
  facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"selectedCount"),AttributeSchema.Type.INTEGER);
  return JdbcOperationConfiguration.attributes(new AttributeSchema(facts));
 }
 public void execute(Database database)throws CustomChangeException{try{var c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();require(!c.getAutoCommit(),"Transactional migration required");migrate(new JdbcTemplate(new SingleConnectionDataSource(c,true)));}catch(Exception e){throw new CustomChangeException("Independent demo retry registration refused",e);}}
 static void migrate(JdbcTemplate jdbc){
  var head=one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
  long revision=((Number)head.get("revision")).longValue(),next=Math.addExact(revision,1);
  var definitions=jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE");
  var bindings=jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE");
  require(head.get("digest").equals(SchedulingResultDiscardConfigurationMigration.digest(definitions,bindings,revision)),"Full configuration digest differs");
  require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?",Long.class,ID)==0,"Receipt collision");
  require(jdbc.queryForObject("SELECT COUNT(*) FROM api_resource_binding WHERE http_method='POST' AND route_template=?",Long.class,ROUTE)==0,"Route collision");
  var scopes=jdbc.queryForList("SELECT tenant_id,resource_level FROM api_endpoint WHERE method='POST' AND BINARY uri=BINARY '/demo/export-usage/commit/generate' AND enabled=TRUE ORDER BY id FOR UPDATE");
  require(!scopes.isEmpty(),"Existing generate carriers required");
  var owners=new ArrayList<Map<String,Object>>();var seen=new HashSet<String>();
  for(var scope:scopes){
   boolean platform="PLATFORM".equals(scope.get("resource_level"));require(platform?scope.get("tenant_id")==null:"TENANT".equals(scope.get("resource_level"))&&scope.get("tenant_id")!=null,"Invalid carrier scope");
   require(seen.add(scope.get("resource_level")+":"+scope.get("tenant_id")),"Duplicate scope");
   var owner=one(jdbc.queryForList("SELECT * FROM ui_action WHERE tenant_id <=> ? AND resource_level=? AND action_key='demo-usage-generate' AND enabled=TRUE FOR UPDATE",scope.get("tenant_id"),scope.get("resource_level")));
   require(owner.get("parent_menu_id")!=null&&owner.get("page_path")!=null,"Original page ownership required");owners.add(owner);
   require(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id <=> ? AND permission_code=?",Long.class,scope.get("tenant_id"),action(platform))==0,"Permission collision");
   require(jdbc.queryForObject("SELECT COUNT(*) FROM ui_action WHERE tenant_id <=> ? AND (name='demo-generation-retry' OR action_key='demo-generation-retry')",Long.class,scope.get("tenant_id"))==0,"UI collision");
   require(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id <=> ? AND (name='demo-generation-retry-post' OR (method='POST' AND uri_shape=?))",Long.class,scope.get("tenant_id"),ROUTE.replace("{jobId}","{}"))==0,"API collision");
  }
  for(boolean platform:List.of(false,true)){
   require(definitions.stream().noneMatch(r->action(platform).equals(r.get("action"))),"Action collision");
   require(bindings.stream().noneMatch(r->point(platform).equals(r.get("execution_point"))),"Point collision");
  }
  for(boolean platform:List.of(false,true)){
   jdbc.update("INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision) VALUES(?,'native-demo-generation-control',?,FALSE,?)",action(platform),attributes(),next);
   jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)",point(platform),action(platform),next);
  }
  long binding=jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM api_resource_binding FOR UPDATE",Long.class);
  jdbc.update("INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission) VALUES(?,'NativeDemoGenerationRetry','POST',?,'{\"jobId\":\"UUID\"}',?,?,'{jobId}','PLATFORM_OR_TENANT','SCOPE_ONLY')",binding,ROUTE,point(false),point(true));
  var carriers=new ArrayList<Map<String,Object>>();
  for(var owner:owners){
   Object tenant=owner.get("tenant_id"),level=owner.get("resource_level");boolean platform="PLATFORM".equals(level);
   jdbc.update("INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,tenant_id) VALUES(?,'恢复示例生成派发','demo','retry','OTHER',TRUE,TRUE,?)",action(platform),tenant);
   long permission=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
   jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,requirements_revision,enabled) VALUES(?,?,'demo-generation-retry-post','恢复示例生成派发',?,?,'POST',?,1,TRUE)",tenant,level,ROUTE,ROUTE.replace("{jobId}","{}"),permission);
   long api=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
   jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,0,?,FALSE)",tenant,api,permission);
   jdbc.update("INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,parent_menu_id,parent_ui_action_id,sort,enabled,presentation_kind,dependency_revision,dependency_declared,requirements_revision,required_permission_id) VALUES(?,?,'demo-generation-retry','恢复示例生成派发','demo-generation-retry',?,?,?,100,TRUE,'UI_ACTION',1,TRUE,1,?)",tenant,level,owner.get("page_path"),owner.get("parent_menu_id"),owner.get("parent_ui_action_id"),permission);
   long ui=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
   jdbc.update("INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,0,?,FALSE)",tenant,ui,permission);
   jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED','EXECUTE','CURRENT_ACTION',?,?)",ui,api,action(platform),point(platform));
   jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",tenant,level,tenant,ID);
   carriers.add(Map.of("permissionId",permission,"apiId",api,"uiActionId",ui));
  }
  jdbc.update("UPDATE operation_definition SET revision=?",next);jdbc.update("UPDATE operation_execution_binding SET revision=?",next);
  String digest=SchedulingResultDiscardConfigurationMigration.digest(jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE"),jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE"),next);
  require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",next,digest,revision,head.get("digest"))==1,"Head conflict");
  String receipt=JsonMapper.builder().build().writeValueAsString(Map.of("beforeHead",head,"definitionsBefore",definitions,"bindingsBefore",bindings,"revision",next,"digest",digest,"carriers",carriers,"grantsCreated",0,"sourcesActivated",0));
  require(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,receipt,JdbcOperationConfiguration.sha(receipt))==1,"Receipt write failed");
 }
 private static Map<String,Object> one(List<Map<String,Object>> rows){require(rows.size()==1,"Unique existing configuration required");return rows.getFirst();}
 private static void require(boolean valid,String message){if(!valid)throw new IllegalStateException(message);}
 public String getConfirmationMessage(){return "Independent demo retry registered without grants";}
 public void setUp(){} public void setFileOpener(ResourceAccessor accessor){} public ValidationErrors validate(Database database){return new ValidationErrors();}
}
