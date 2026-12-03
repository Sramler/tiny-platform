package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import tools.jackson.databind.json.JsonMapper;

/** Preserve existing effective demo field access with immutable successor receipts; never activate a missing source. */
public final class FieldAuthorizationMigration implements CustomTaskChange {
 private static final JsonMapper JSON=JsonMapper.builder().build();
 private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
 private String migrationId="495-explicit-field-authorization";
 public void setMigrationId(String value){
  if(!Set.of("495-explicit-field-authorization","496-create-field-authorization").contains(value))throw new IllegalArgumentException("Unreviewed field migration");
  migrationId=value;
 }
 private String sequence(){return migrationId.substring(0,3);}
 private record Definition(String action,String resource,String attributes,boolean template,long revision,String fields){}
 @Override public void execute(Database database)throws CustomChangeException{
  try{
   var c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
   try(var s=c.createStatement();var r=s.executeQuery("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE")){if(!r.next())throw new IllegalStateException("Policy head absent");}
   long beforeRevision;String beforeDigest;
   try(var s=c.createStatement();var r=s.executeQuery("SELECT revision,digest FROM operation_configuration_head WHERE id=1 FOR UPDATE")){if(!r.next())throw new IllegalStateException("Operation head absent");beforeRevision=r.getLong(1);beforeDigest=r.getString(2);}
   var definitions=definitions(c);var bindings=new TreeMap<String,String>();
   try(var s=c.createStatement();var r=s.executeQuery("SELECT execution_point,action,revision FROM operation_execution_binding ORDER BY execution_point FOR UPDATE")){while(r.next()){if(r.getLong(3)!=beforeRevision)throw new IllegalStateException("Binding revision drift");bindings.put(r.getString(1),r.getString(2));}}
   if(!digest(definitions,bindings,beforeRevision).equals(beforeDigest))throw new IllegalStateException("Original operation digest mismatch");
   var configured=new TreeMap<String,FieldAccess.Capabilities>();
   // Frozen migration input; future providers cannot widen this historical conversion.
   try(var input=FieldAuthorizationMigration.class.getResourceAsStream("/migration/"+sequence()+"-field-capabilities.json")){
    if(input==null)throw new IllegalStateException("Frozen field migration input absent");
    for(var entry:JSON.readTree(input)){
     var readable=new TreeSet<String>();entry.path("readable").forEach(v->readable.add(v.asText()));
     var writable=new TreeSet<String>();entry.path("writable").forEach(v->writable.add(v.asText()));
     var capabilities=new FieldAccess.Capabilities(readable,writable);String action=null;var frozenPoints=new TreeSet<String>();
     for(var point:entry.path("executionPoints")){
      frozenPoints.add(point.asText());String mapped=bindings.get(point.asText());if(mapped==null)throw new IllegalStateException("Frozen execution point absent");
      if(action!=null&&!action.equals(mapped))throw new IllegalStateException("Frozen execution points disagree");action=mapped;
     }
     String resolvedAction=action;var actualPoints=new TreeSet<String>();bindings.forEach((point,mapped)->{if(mapped.equals(resolvedAction))actualPoints.add(point);});
     if(!actualPoints.equals(frozenPoints))throw new IllegalStateException("Frozen action has extra or missing execution points");
     if(action==null||configured.putIfAbsent(action,capabilities)!=null)throw new IllegalStateException("Frozen field action collision");
    }
   }
   if(configured.size()!=(sequence().equals("495")?4:2))throw new IllegalStateException("Reviewed demo action boundary changed");
   for(String action:configured.keySet()){
    var definition=definitions.stream().filter(d->d.action.equals(action)).findFirst().orElseThrow();
    if(!"native-demo-usage-row".equals(definition.resource))throw new IllegalStateException("Frozen object type mismatch");
   }
   var receipts=new ArrayList<Map<String,Object>>();
   for(var entry:configured.entrySet()){
    try(var s=c.prepareStatement("UPDATE operation_definition SET field_capabilities_document=? WHERE action=? AND field_capabilities_document IS NULL")){s.setString(1,JdbcOperationConfiguration.fields(entry.getValue()));s.setString(2,entry.getKey());if(s.executeUpdate()!=1)throw new IllegalStateException("Unexpected prior field configuration");}
    migrateSources(c,entry.getKey(),entry.getValue(),receipts);
   }
   long next=Math.addExact(beforeRevision,1);
   try(var s=c.prepareStatement("UPDATE operation_definition SET revision=?")){s.setLong(1,next);s.executeUpdate();}
   try(var s=c.prepareStatement("UPDATE operation_execution_binding SET revision=?")){s.setLong(1,next);s.executeUpdate();}
   String after=digest(definitions(c),bindings,next);
   try(var s=c.prepareStatement("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?")){s.setLong(1,next);s.setString(2,after);s.setLong(3,beforeRevision);s.setString(4,beforeDigest);if(s.executeUpdate()!=1)throw new IllegalStateException("Configuration CAS failed");}
   var doc=new LinkedHashMap<String,Object>();doc.put("migration",migrationId);doc.put("beforeRevision",beforeRevision);doc.put("beforeDigest",beforeDigest);doc.put("afterRevision",next);doc.put("afterDigest",after);doc.put("sources",receipts);doc.put("fieldCapabilities",configured);
   try(var statement=c.createStatement();var result=statement.executeQuery("SELECT DATABASE(),@@server_uuid")){
    if(!result.next())throw new IllegalStateException("Deployment identity absent");doc.put("database",result.getString(1));doc.put("serverUuid",result.getString(2));
   }
   String text=JSON.writeValueAsString(doc);
   try(var s=c.prepareStatement("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)")){s.setString(1,migrationId);s.setString(2,text);s.setString(3,JdbcOperationConfiguration.sha(text));s.executeUpdate();}
  }catch(Exception e){throw new CustomChangeException("Field source migration refused; transaction must roll back",e);}
 }
 private void migrateSources(Connection c,String action,FieldAccess.Capabilities fields,List<Map<String,Object>> receipts)throws Exception{
  String sql="SELECT a.*,c.condition_document actual_condition,c.revision actual_revision,b.generation binding_now,g.generation condition_now,r.authorization_document receipt_document,r.authorization_sha256 receipt_hash FROM pbac_source_authorization a JOIN role_permission rp ON rp.id=a.role_permission_id JOIN permission p ON p.id=rp.permission_id AND BINARY p.permission_code=BINARY a.action JOIN role role_owner ON role_owner.id=rp.role_id AND BINARY role_owner.role_level=BINARY a.scope_kind AND ((a.scope_kind='PLATFORM' AND a.scope_id='platform' AND role_owner.tenant_id IS NULL AND rp.tenant_id IS NULL) OR (a.scope_kind='TENANT' AND BINARY CAST(role_owner.tenant_id AS CHAR)=BINARY a.scope_id AND rp.tenant_id=role_owner.tenant_id)) JOIN pbac_grant_condition c ON c.role_permission_id=a.role_permission_id JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=a.role_permission_id JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=a.role_permission_id JOIN pbac_source_authorization_receipt r ON r.receipt_id=a.receipt_id AND r.role_permission_id=a.role_permission_id AND r.binding_generation=a.binding_generation AND r.condition_generation=a.condition_generation AND r.condition_revision=a.condition_revision AND BINARY r.condition_sha256=BINARY a.condition_sha256 AND BINARY r.scope_kind=BINARY a.scope_kind AND BINARY r.scope_id=BINARY a.scope_id AND BINARY r.action=BINARY a.action AND BINARY r.resource_type=BINARY a.resource_type AND r.activated_epoch=a.activated_epoch AND BINARY r.provenance_kind=BINARY a.provenance_kind AND BINARY r.provenance_id=BINARY a.provenance_id WHERE a.action=? ORDER BY a.role_permission_id FOR UPDATE";
  var rows=new ArrayList<Map<String,Object>>();
  try(var s=c.prepareStatement(sql)){s.setString(1,action);try(var r=s.executeQuery()){var m=r.getMetaData();while(r.next()){var row=new LinkedHashMap<String,Object>();for(int i=1;i<=m.getColumnCount();i++)row.put(m.getColumnLabel(i),r.getObject(i));rows.add(row);}}}
  try(var s=c.prepareStatement("SELECT COUNT(*) FROM pbac_source_authorization WHERE action=?")){
   s.setString(1,action);try(var r=s.executeQuery()){r.next();if(r.getLong(1)!=rows.size())throw new IllegalStateException("Active source has missing proof; no partial conversion");}
  }
  for(var row:rows){
   String old=(String)row.get("authorization_document"),oldId=(String)row.get("receipt_id");
   if(!Objects.equals(old,row.get("receipt_document"))||!JdbcOperationConfiguration.sha(old).equals(row.get("receipt_hash"))||!Objects.equals(row.get("authorization_sha256"),row.get("receipt_hash"))||number(row,"condition_revision")!=number(row,"actual_revision")||number(row,"binding_generation")!=number(row,"binding_now")||number(row,"condition_generation")!=number(row,"condition_now")||!JdbcOperationConfiguration.sha((String)row.get("actual_condition")).equals(row.get("condition_sha256")))throw new IllegalStateException("Existing source proof mismatch");
   var original=CODEC.decodeSourceAuthorization(old.getBytes(StandardCharsets.UTF_8));if(original.fieldRules()!=null||!original.id().equals(oldId)||!original.action().equals(action)||!original.resourceType().equals(row.get("resource_type"))||!original.scope().kind().name().equals(row.get("scope_kind"))||!original.scope().id().equals(row.get("scope_id")))throw new IllegalStateException("Unexpected source field state");
   String id="field-"+sequence()+":"+row.get("role_permission_id")+":"+JdbcOperationConfiguration.sha(old).substring(0,16);
   var successor=successor(original,id,action,fields);
   String document=new String(CODEC.encodeSourceAuthorization(successor),StandardCharsets.UTF_8),hash=JdbcOperationConfiguration.sha(document);
   try(var s=c.prepareStatement("INSERT INTO pbac_source_authorization_receipt(receipt_id,role_permission_id,binding_generation,condition_generation,condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at) SELECT ?,role_permission_id,binding_generation,condition_generation,condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,?,?,activated_epoch,provenance_kind,provenance_id,NOW(6) FROM pbac_source_authorization WHERE role_permission_id=? AND receipt_id=?")){s.setString(1,id);s.setString(2,document);s.setString(3,hash);s.setLong(4,number(row,"role_permission_id"));s.setString(5,oldId);if(s.executeUpdate()!=1)throw new IllegalStateException("Receipt append failed");}
   try(var s=c.prepareStatement("UPDATE pbac_source_authorization SET receipt_id=?,authorization_document=?,authorization_sha256=?,created_at=NOW(6) WHERE role_permission_id=? AND receipt_id=?")){s.setString(1,id);s.setString(2,document);s.setString(3,hash);s.setLong(4,number(row,"role_permission_id"));s.setString(5,oldId);if(s.executeUpdate()!=1)throw new IllegalStateException("Source CAS failed");}
   receipts.add(Map.of("binding",number(row,"role_permission_id"),"priorReceipt",oldId,"priorSha256",JdbcOperationConfiguration.sha(old),"successorReceipt",id,"successorSha256",hash));
  }
 }
 static PolicyModel.SourceAuthorization successor(PolicyModel.SourceAuthorization original,String id,String action,FieldAccess.Capabilities fields){
  Objects.requireNonNull(original);Objects.requireNonNull(fields);
  if(original.fieldRules()!=null||!original.action().equals(action)||!original.resourceType().equals("native-demo-usage-row")||id.equals(original.id()))
   throw new IllegalStateException("Only reviewed prior fieldless source may migrate");
  return new PolicyModel.SourceAuthorization(id,original.scope(),original.action(),original.resourceType(),original.allowPolicies(),new FieldAccess.Rules(fields.readable(),fields.writable()));
 }
 private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
 private static List<Definition> definitions(Connection c)throws Exception{var result=new ArrayList<Definition>();try(var s=c.createStatement();var r=s.executeQuery("SELECT action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document FROM operation_definition ORDER BY action FOR UPDATE")){while(r.next())result.add(new Definition(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4),r.getLong(5),r.getString(6)));}return result;}
 private static String digest(List<Definition> definitions,Map<String,String> bindings,long revision)throws Exception{
  var text=new StringBuilder();for(var d:definitions){if(d.revision!=revision)throw new IllegalStateException("Definition revision mismatch");var attrs=new TreeMap<String,Map<String,String>>();for(var a:JSON.readTree(d.attributes)){var row=new LinkedHashMap<String,String>();row.put("namespace",a.path("namespace").asText());row.put("name",a.path("name").asText());row.put("type",a.path("type").asText());attrs.put(row.get("namespace")+"."+row.get("name"),row);}text.append(d.action).append('\t').append(d.resource).append('\t').append(revision).append('\t').append(d.template).append('\t').append(JSON.writeValueAsString(attrs.values()));if(d.fields!=null)text.append('\t').append(JdbcOperationConfiguration.fields(JSON.readValue(d.fields,FieldAccess.Capabilities.class)));text.append('\n');}bindings.forEach((p,a)->text.append(p).append('\t').append(a).append('\t').append(revision).append('\n'));return JdbcOperationConfiguration.sha(text.toString());
 }
 @Override public String getConfirmationMessage(){return "Field capabilities registered and existing active sources preserved with immutable successor receipts";}
 @Override public void setUp(){}
 @Override public void setFileOpener(ResourceAccessor accessor){}
 @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
