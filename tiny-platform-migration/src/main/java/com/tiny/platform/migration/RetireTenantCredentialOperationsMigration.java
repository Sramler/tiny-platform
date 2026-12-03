package com.tiny.platform.migration;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.sql.*;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import tools.jackson.databind.json.JsonMapper;

/** Retires unreferenced tenant credential declarations; never converts them to global password rights. */
public final class RetireTenantCredentialOperationsMigration implements CustomTaskChange {
 static final Set<String> ACTIONS=Set.of("system:user:credential:read","system:user:credential:replace");
 private static final JsonMapper JSON=JsonMapper.builder().build();
 private record Definition(String action,String resource,String attributes,boolean template,long revision,String fields){}
 @Override public void execute(Database database)throws CustomChangeException{
  try{
   var c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
   try(var s=c.createStatement();var r=s.executeQuery("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE")){if(!r.next())throw new IllegalStateException("Policy head absent");}
   long revision;String before;
   try(var s=c.createStatement();var r=s.executeQuery("SELECT revision,digest FROM operation_configuration_head WHERE id=1 FOR UPDATE")){if(!r.next())throw new IllegalStateException("Operation head absent");revision=r.getLong(1);before=r.getString(2);}
   var definitions=definitions(c);var bindings=new TreeMap<String,String>();
   try(var s=c.createStatement();var r=s.executeQuery("SELECT execution_point,action,revision FROM operation_execution_binding ORDER BY execution_point FOR UPDATE")){while(r.next()){if(r.getLong(3)!=revision)throw new IllegalStateException("Binding drift");bindings.put(r.getString(1),r.getString(2));}}
   if(!digest(definitions,bindings,revision).equals(before))throw new IllegalStateException("Operation digest mismatch");
   var archived=new ArrayList<Map<String,Object>>();
   for(String action:new TreeSet<>(ACTIONS)){
    var definition=definitions.stream().filter(d->d.action.equals(action)).findFirst().orElseThrow();
    String point=action.endsWith(":read")?"identity.tenant.password.read":"identity.tenant.password.replace";
    if(!definition.resource.equals("native-identity")||!action.equals(bindings.get(point))||bindings.values().stream().filter(action::equals).count()!=1)throw new IllegalStateException("Retirement boundary changed");
    requireNoReferences(c,action);
    try(var s=c.prepareStatement("SELECT id,tenant_id,enabled FROM permission WHERE permission_code=? ORDER BY id FOR UPDATE")){s.setString(1,action);try(var r=s.executeQuery()){while(r.next()){var row=new LinkedHashMap<String,Object>();row.put("permissionId",r.getLong(1));row.put("tenantId",r.getObject(2));row.put("enabled",r.getBoolean(3));row.put("action",action);archived.add(row);}}}
    try(var s=c.prepareStatement("UPDATE permission SET enabled=FALSE,updated_at=UTC_TIMESTAMP(6) WHERE permission_code=?")){s.setString(1,action);s.executeUpdate();}
    try(var s=c.prepareStatement("DELETE FROM operation_execution_binding WHERE execution_point=? AND action=?")){s.setString(1,point);s.setString(2,action);if(s.executeUpdate()!=1)throw new IllegalStateException("Binding removal failed");}
    try(var s=c.prepareStatement("DELETE FROM operation_definition WHERE action=? AND revision=?")){s.setString(1,action);s.setLong(2,revision);if(s.executeUpdate()!=1)throw new IllegalStateException("Definition removal failed");}
    bindings.remove(point);
   }
   long next=Math.addExact(revision,1);
   for(String table:List.of("operation_definition","operation_execution_binding"))try(var s=c.prepareStatement("UPDATE "+table+" SET revision=?")){s.setLong(1,next);s.executeUpdate();}
   String after=digest(definitions(c),bindings,next);
   try(var s=c.prepareStatement("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?")){s.setLong(1,next);s.setString(2,after);s.setLong(3,revision);s.setString(4,before);if(s.executeUpdate()!=1)throw new IllegalStateException("Head CAS failed");}
   var doc=new LinkedHashMap<String,Object>();doc.put("migration","497-retire-tenant-credential-operations");doc.put("priorRevision",revision);doc.put("priorDigest",before);doc.put("revision",next);doc.put("digest",after);doc.put("archivedPermissions",archived);doc.put("retiredDefinitions",definitions.stream().filter(d->ACTIONS.contains(d.action)).toList());
   try(var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(),@@server_uuid")){if(!r.next())throw new IllegalStateException("Deployment identity absent");doc.put("database",r.getString(1));doc.put("serverUuid",r.getString(2));}
   String text=JSON.writeValueAsString(doc);
   try(var s=c.prepareStatement("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES('497-retire-tenant-credential-operations',?,?)")){s.setString(1,text);s.setString(2,JdbcOperationConfiguration.sha(text));s.executeUpdate();}
  }catch(Exception e){throw new CustomChangeException("Credential operation retirement refused; roll back",e);}
 }
 static void requireNoReferences(Connection c,String action)throws SQLException{
  String point=action.endsWith(":read")?"identity.tenant.password.read":"identity.tenant.password.replace";
  // Inspect both scope columns, including dormant bindings: no surviving route may name a retired point.
  assertAbsent(c,"SELECT id,scope FROM api_resource_binding WHERE tenant_execution_point=? FOR UPDATE",point);
  assertAbsent(c,"SELECT id,scope FROM api_resource_binding WHERE platform_execution_point=? FOR UPDATE",point);
  for(String table:List.of("role_permission","menu_permission_requirement","ui_action_permission_requirement","api_endpoint_permission_requirement"))assertAbsent(c,"SELECT r.permission_id FROM "+table+" r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code=? FOR UPDATE",action);
  for(String table:List.of("pbac_source_authorization","pbac_source_authorization_receipt","account_baseline_rule","operation_verification_policy"))assertAbsent(c,"SELECT action FROM "+table+" WHERE action=? FOR UPDATE",action);
  var columns=new ArrayList<String[]>();
  try(var s=c.createStatement();var r=s.executeQuery("SELECT table_name,column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND (table_name LIKE '%asset%' OR table_name LIKE '%template%' OR table_name LIKE '%policy%' OR table_name LIKE '%proposal%' OR table_name LIKE '%grant_limit%' OR table_name='pbac_tenant_baseline') AND data_type IN ('json','text','longtext','mediumtext','blob','longblob','mediumblob')")){while(r.next())columns.add(new String[]{r.getString(1),r.getString(2)});}
  for(var column:columns){if(!column[0].matches("[a-z0-9_]+")||!column[1].matches("[a-z0-9_]+"))throw new SQLException("Unsafe schema name");assertAbsent(c,"SELECT 1 FROM `"+column[0]+"` WHERE LOCATE(?,CONVERT(`"+column[1]+"` USING utf8mb4))>0 FOR UPDATE",action);}
 }
 private static void assertAbsent(Connection c,String sql,String action)throws SQLException{try(var s=c.prepareStatement(sql)){s.setString(1,action);try(var r=s.executeQuery()){if(r.next())throw new IllegalStateException("Retired action still referenced: "+action);}}}
 private static List<Definition> definitions(Connection c)throws Exception{var result=new ArrayList<Definition>();try(var s=c.createStatement();var r=s.executeQuery("SELECT action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document FROM operation_definition ORDER BY action FOR UPDATE")){while(r.next())result.add(new Definition(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4),r.getLong(5),r.getString(6)));}return result;}
 private static String digest(List<Definition> definitions,Map<String,String> bindings,long revision)throws Exception{
  var text=new StringBuilder();for(var d:definitions){if(d.revision!=revision)throw new IllegalStateException("Definition revision mismatch");var attrs=new TreeMap<String,Map<String,String>>();for(var a:JSON.readTree(d.attributes)){var row=new LinkedHashMap<String,String>();row.put("namespace",a.path("namespace").asText());row.put("name",a.path("name").asText());row.put("type",a.path("type").asText());attrs.put(row.get("namespace")+"."+row.get("name"),row);}text.append(d.action).append('\t').append(d.resource).append('\t').append(revision).append('\t').append(d.template).append('\t').append(JSON.writeValueAsString(attrs.values()));if(d.fields!=null)text.append('\t').append(JdbcOperationConfiguration.fields(JSON.readValue(d.fields,FieldAccess.Capabilities.class)));text.append('\n');}bindings.forEach((p,a)->text.append(p).append('\t').append(a).append('\t').append(revision).append('\n'));return JdbcOperationConfiguration.sha(text.toString());
 }
 @Override public String getConfirmationMessage(){return "Unreferenced tenant credential operations archived without replacement grants";}
 @Override public void setUp(){}
 @Override public void setFileOpener(ResourceAccessor accessor){}
 @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
