package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.service.HandlerControlService;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Independent automatic-control consent and target receipts; execute permission never authorizes cover effects. */
public final class SchedulingCoverCoordinator implements DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

 public static final int MAX_TARGETS=16;
 private static final String WORKLOAD="scheduling-worker";
 private final JdbcTemplate jdbc;
 private final SchedulingInstanceResourceResolver execution;
 private final java.util.function.Supplier<DelegationAuthority> authority;
 private final ObjectProvider<HandlerControlService> handlers;
 private final TransactionTemplate tx;
 private final ObjectMapper json=new ObjectMapper();
 public SchedulingCoverCoordinator(DataSource source,SchedulingInstanceResourceResolver execution,java.util.function.Supplier<DelegationAuthority> authority,ObjectProvider<HandlerControlService> handlers,PlatformTransactionManager manager,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);
  this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.execution=execution;this.authority=authority;this.handlers=handlers;this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
 }
 @Override public Set<String> actions(){return Set.of(((registry).requireExecutionPoints(switch(String.valueOf((false))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),((registry).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));}
 private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Cover requires the protected business transaction");}
 private static long number(Map<String,Object> row,String key){return((Number)row.get(key)).longValue();}
 private static String text(Object value){return value instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):Objects.toString(value,"");}
 private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
 private static Map<PolicyModel.Attribute,PolicyModel.Value> facts(Map<String,Object> values){var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();values.forEach((key,value)->{if(value!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));});return facts;}
 private Map<String,Object> instance(long id,Long tenant){var rows=jdbc.queryForList("SELECT * FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);if(rows.size()!=1)throw new SecurityException("Exact native cover instance unavailable");var row=rows.getFirst();NativeExecutionSnapshotCodec.read(text(row.get("execution_snapshot")),number(row,"task_id"));return row;}
 private String leaseIdentity(long id){var rows=jdbc.queryForList("SELECT delegation_id,workload_principal,worker_id,epoch,input_hash FROM scheduling_execution_lease WHERE instance_id=? FOR UPDATE",id);return rows.isEmpty()?hash(""):hash(json.writeValueAsString(new TreeMap<>(rows.getFirst())));}
 private long leaseEpoch(long id){var rows=jdbc.queryForList("SELECT epoch FROM scheduling_execution_lease WHERE instance_id=? FOR UPDATE",id);return rows.isEmpty()?0:number(rows.getFirst(),"epoch");}
 private long physicalEpoch(long id,Long tenant,int attempt){var rows=jdbc.queryForList("SELECT execution_epoch FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? FOR UPDATE",id,tenant,attempt);return rows.isEmpty()?0:number(rows.getFirst(),"execution_epoch");}
 private static String input(Map<String,Object> row){return hash(text(row.get("execution_snapshot"))+"\n"+text(row.get("params")));}
 private Map<String,Object> ownedTarget(long id,Long tenant){
  var rows=jdbc.queryForList("SELECT t.* FROM scheduling_cover_target t JOIN scheduling_cover_batch b ON b.id=t.batch_id AND b.tenant_id <=> t.tenant_id WHERE t.id=? AND t.tenant_id <=> ? FOR UPDATE",id,tenant);
  if(rows.size()!=1)throw new SecurityException("Exact cover receipt unavailable");var receipt=rows.getFirst();var current=instance(number(receipt,"target_instance_id"),tenant);var origin=instance(number(receipt,"origin_instance_id"),tenant);
  if(number(current,"task_id")!=number(receipt,"task_id")||number(origin,"task_id")!=number(receipt,"task_id")||number(current,"id")>=number(origin,"id")||number(current,"attempt_no")!=number(receipt,"attempt_no")
    ||!Objects.equals(current.get("authorization_subject_id"),receipt.get("original_target_subject_id"))||!Objects.equals(current.get("authorization_delegation_id"),receipt.get("original_target_delegate_id"))
    ||!input(current).equals(receipt.get("target_input_hash"))||!leaseIdentity(number(current,"id")).equals(receipt.get("target_lease_identity_hash"))||leaseEpoch(number(current,"id"))!=number(receipt,"target_lease_epoch")
    ||physicalEpoch(number(current,"id"),tenant,(int)number(receipt,"attempt_no"))!=number(receipt,"target_physical_epoch")||!Objects.equals(origin.get("authorization_subject_id"),receipt.get("subject_id")))throw new SecurityException("Cover target input, scope, original identity or execution epoch changed");
  if("DRAFT".equals(receipt.get("phase"))&&number(current,"command_revision")!=number(receipt,"target_revision"))throw new SecurityException("Cover target CAS changed before acceptance");
  Long latest=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_cover_target WHERE target_instance_id=? AND tenant_id <=> ?",Long.class,current.get("id"),tenant);if(latest==null||latest!=id)throw new SecurityException("Cover target consent superseded");
  return receipt;
 }
 private static String receiptHash(Map<String,Object> row){var immutable=new TreeMap<String,Object>();for(String field:List.of("id","tenant_id","batch_id","origin_instance_id","target_instance_id","subject_id","original_target_subject_id","original_target_delegate_id","task_id","attempt_no","target_revision","target_input_hash","target_lease_epoch","target_physical_epoch","target_lease_identity_hash","original_state","target_state","handler_control_id"))immutable.put(field,row.get(field));return hash(new ObjectMapper().writeValueAsString(immutable));}
 private DelegationAuthority.Binding bindingFor(Map<String,Object> row,Long tenant){return SchedulingCoverBindings.binding(registry,number(row,"subject_id"),tenant,"target:"+number(row,"id"),"0",receiptHash(row));}
 public DelegationAuthority.Binding targetBinding(long id,Long tenant){return bindingFor(ownedTarget(id,tenant),tenant);}
 public void require(long id,Long tenant,DelegationAuthority.Stage stage){var row=ownedTarget(id,tenant);if(row.get("authorization_delegation_id")==null)throw new SecurityException("Cover target has no original control proof");authority.get().revalidate(UUID.fromString(row.get("authorization_delegation_id").toString()),List.of(bindingFor(row,tenant)),WORKLOAD,stage);}
 @Override public Resource resolve(DelegationAuthority.Binding expected,DelegationAuthority.Stage stage){
  transaction();if(!("scheduling-cover").equals(expected.resourceType())||!actions().contains(expected.action()))throw new SecurityException("Unknown cover purpose");Long tenant=expected.scopeId();String id=expected.resourceId();
  if(id.matches("task:[1-9][0-9]{0,18}")){
   long task=Long.parseLong(id.substring(5));var actual=SchedulingCoverBindings.template(registry,execution,task,tenant,expected.subjectId());
   String strategy=jdbc.queryForObject("SELECT block_strategy FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",String.class,task,tenant);if(!"COVER".equals(strategy)||!actual.equals(expected))throw new SecurityException("Cover template is not the fixed declared definition");
   var values=new LinkedHashMap<String,Object>();values.put("kind","ROOT");values.put("id",task);values.put("taskId",task);values.put("createdBy",expected.subjectId());values.put("tenantId",tenant);values.put("currentState","CONSENT");values.put("proposedState","CANCELLED");values.put("revision",actual.resourceRevision());values.put("inputHash",actual.inputHash());return new Resource((((tenant==null)?"platform.":"tenant.")+"scheduling.task.cover"),id,actual.resourceRevision(),actual.inputHash(),facts(values));
  }
  if(id.matches("origin:[1-9][0-9]{0,18}")){
   long instance=Long.parseLong(id.substring(7));var row=instance(instance,tenant);var snapshot=NativeExecutionSnapshotCodec.read(text(row.get("execution_snapshot")),number(row,"task_id"));if(!"COVER".equals(snapshot.getTask().getBlockStrategy())||row.get("authorization_subject_id")!=null&&number(row,"authorization_subject_id")!=expected.subjectId())throw new SecurityException("Cover origin differs from original actor or declaration");
   var actual=execution.current(instance,tenant);if(!actual.revision().equals(expected.resourceRevision())||!actual.hash().equals(expected.inputHash()))throw new SecurityException("Cover origin immutable input changed");
   var values=new LinkedHashMap<String,Object>();values.put("kind","ROOT");values.put("id",row.get("task_id"));values.put("taskId",row.get("task_id"));values.put("originInstanceId",instance);values.put("createdBy",expected.subjectId());values.put("tenantId",tenant);values.put("currentState","CONSENT");values.put("proposedState","CANCELLED");values.put("revision",actual.revision());values.put("inputHash",actual.hash());return new Resource((((tenant==null)?"platform.":"tenant.")+"scheduling.task.cover"),id,actual.revision(),actual.hash(),facts(values));
  }
  if(!id.matches("target:[1-9][0-9]{0,18}"))throw new SecurityException("Unknown cover object");long target=Long.parseLong(id.substring(7));var row=ownedTarget(target,tenant);var actual=bindingFor(row,tenant);if(!actual.equals(expected))throw new SecurityException("Cover receipt immutable intent changed");
  if(row.get("handler_control_id")!=null)handlers.getObject().validateCoverControl(number(row,"handler_control_id"),tenant,target);
  var values=new LinkedHashMap<String,Object>();values.put("kind","TARGET");values.put("id",row.get("task_id"));values.put("taskId",row.get("task_id"));values.put("instanceId",row.get("target_instance_id"));values.put("originInstanceId",row.get("origin_instance_id"));values.put("createdBy",row.get("original_target_subject_id"));values.put("tenantId",tenant);values.put("currentState",row.get("original_state"));values.put("proposedState",row.get("target_state"));values.put("revision",row.get("target_revision"));values.put("executionEpoch",row.get("target_physical_epoch"));values.put("inputHash",row.get("target_input_hash"));return new Resource((((tenant==null)?"platform.":"tenant.")+"scheduling.task.cover"),id,"0",actual.inputHash(),facts(values));
 }
 @Override public boolean supportsScheduleConsent(List<DelegationAuthority.Binding> bindings,Instant until,String workload){return WORKLOAD.equals(workload)&&execution.supportsScheduleConsent(bindings,until,workload);}
 @Override public boolean admitsDerived(List<DelegationAuthority.Binding> parents,DelegationAuthority.Binding child){
  if(!("scheduling-cover").equals(child.resourceType()))return false;Long tenant=child.scopeId();
  if(child.resourceId().startsWith("origin:")){var row=instance(Long.parseLong(child.resourceId().substring(7)),tenant);return parents.stream().anyMatch(parent->parent.resourceType().equals(("scheduling-cover"))&&parent.resourceId().equals("task:"+row.get("task_id"))&&parent.action().equals(child.action()));}
  if(child.resourceId().startsWith("target:")){var row=ownedTarget(Long.parseLong(child.resourceId().substring(7)),tenant);return parents.stream().anyMatch(parent->parent.resourceType().equals(("scheduling-cover"))&&parent.resourceId().equals("origin:"+row.get("origin_instance_id"))&&parent.action().equals(child.action()));}
  return false;
 }
 /** Called only after original dispatch PEP and while holding the task row reservation lock. */
 public void beforeReservation(SchedulingTaskInstance origin){
  transaction();if(!SchedulingCoverBindings.requested(origin))return;
  Long tenant=origin.getTenantId();var fixedOrigin=instance(origin.getId(),tenant);
  if(origin.getAuthorizationSubjectId()==null||origin.getAuthorizationDelegationId()==null)throw new SecurityException("Cover requires native original consent");
  UUID parent=UUID.fromString(origin.getAuthorizationDelegationId());long actor=origin.getAuthorizationSubjectId();
  var existing=jdbc.queryForList("SELECT * FROM scheduling_cover_batch WHERE origin_instance_id=? AND tenant_id <=> ? FOR UPDATE",origin.getId(),tenant);
  if(!existing.isEmpty()){
   var batch=existing.getFirst();if(number(batch,"subject_id")!=actor||!parent.toString().equals(batch.get("parent_delegation_id")))throw new SecurityException("Cover origin consent changed");
   for(var receipt:jdbc.queryForList("SELECT id FROM scheduling_cover_target WHERE batch_id=? ORDER BY id FOR UPDATE",batch.get("id")))require(number(receipt,"id"),tenant,DelegationAuthority.Stage.DISPATCH);
   return;
  }
  var targets=jdbc.queryForList("SELECT id FROM scheduling_task_instance WHERE task_id=? AND tenant_id <=> ? AND id<? AND (execution_active=TRUE OR status IN ('PENDING','RESERVED','RUNNING')) ORDER BY id LIMIT ? FOR UPDATE",origin.getTaskId(),tenant,origin.getId(),MAX_TARGETS+1);
  if(targets.size()>MAX_TARGETS)throw new SecurityException("Cover target budget exceeded");
  if(targets.isEmpty())return;
  UUID batchId=UUID.nameUUIDFromBytes(("scheduling-cover:"+origin.getId()+":"+parent).getBytes(StandardCharsets.UTF_8));
  jdbc.update("INSERT INTO scheduling_cover_batch(id,tenant_id,origin_instance_id,subject_id,parent_delegation_id,target_count,phase) VALUES(?,?,?,?,?,?,'DRAFT')",batchId.toString(),tenant,origin.getId(),actor,parent.toString(),targets.size());
  var receipts=new ArrayList<Long>();var groups=new ArrayList<List<DelegationAuthority.Binding>>();
  for(var candidate:targets){
   long id=number(candidate,"id");var target=instance(id,tenant);
   if(target.get("authorization_subject_id")==null||target.get("authorization_delegation_id")==null)throw new SecurityException("Cover cannot adopt a historical execution");
   int attempt=(int)number(target,"attempt_no");long physical=physicalEpoch(id,tenant,attempt);
   jdbc.update("""
    INSERT INTO scheduling_cover_target(tenant_id,batch_id,origin_instance_id,target_instance_id,subject_id,
      original_target_subject_id,original_target_delegate_id,task_id,attempt_no,target_revision,target_input_hash,
      target_lease_epoch,target_physical_epoch,target_lease_identity_hash,original_state,phase)
      VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'DRAFT')
    """,tenant,batchId.toString(),origin.getId(),id,actor,target.get("authorization_subject_id"),target.get("authorization_delegation_id"),origin.getTaskId(),attempt,number(target,"command_revision"),input(target),leaseEpoch(id),physical,leaseIdentity(id),target.get("status"));
   long receipt=Objects.requireNonNull(jdbc.queryForObject("SELECT id FROM scheduling_cover_target WHERE batch_id=? AND target_instance_id=?",Long.class,batchId.toString(),id));
   if(physical>0){
    UUID command=UUID.nameUUIDFromBytes((batchId+":"+receipt).getBytes(StandardCharsets.UTF_8));
    long control=handlers.getObject().planCoverControl(receipt,id,tenant,actor,command);
    jdbc.update("UPDATE scheduling_cover_target SET handler_control_id=? WHERE id=? AND phase='DRAFT'",control,receipt);
   }
   receipts.add(receipt);groups.add(List.of(targetBinding(receipt,tenant)));
  }
  // All actual targets and both user/workload policies are checked before the first effect.
  var children=authority.get().deriveBatch(parent,groups,batchId,WORKLOAD);
  if(children.size()!=receipts.size())throw new SecurityException("Incomplete cover derivation");
  for(int position=0;position<receipts.size();position++)jdbc.update("UPDATE scheduling_cover_target SET authorization_delegation_id=? WHERE id=? AND phase='DRAFT'",children.get(position).id().toString(),receipts.get(position));
  for(long receipt:receipts){
   var row=ownedTarget(receipt,tenant);require(receipt,tenant,DelegationAuthority.Stage.FINAL_COMMIT);
   if(row.get("handler_control_id")!=null)handlers.getObject().activateCoverControl(number(row,"handler_control_id"),tenant,receipt,UUID.fromString(row.get("authorization_delegation_id").toString()));
   else if(Boolean.TRUE.equals(instance(number(row,"target_instance_id"),tenant).get("execution_active")))
    jdbc.update("UPDATE scheduling_task_instance SET cover_requested=TRUE WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND command_revision=?",row.get("target_instance_id"),tenant,row.get("attempt_no"),row.get("target_revision"));
   else cancelPlain(row,tenant);
   jdbc.update("UPDATE scheduling_cover_target SET phase=? WHERE id=? AND phase='DRAFT'",row.get("handler_control_id")!=null?"MANAGED":"WAITING_EXIT",receipt);
  }
  jdbc.update("UPDATE scheduling_cover_batch SET phase='ACCEPTED' WHERE id=? AND phase='DRAFT'",batchId.toString());
 }
 private void cancelPlain(Map<String,Object> row,Long tenant){
  long id=number(row,"target_instance_id");var current=instance(id,tenant);
  if(Boolean.TRUE.equals(current.get("execution_active")))throw new SecurityException("Cover has no physical exit confirmation");
  if(physicalEpoch(id,tenant,(int)number(row,"attempt_no"))!=0)throw new SecurityException("Managed execution requires its own physical acknowledgement");
  jdbc.update("UPDATE scheduling_task_instance SET status='CANCELLED',execution_active=FALSE,cover_requested=FALSE,locked_by=NULL,lock_time=NULL,next_retry_at=NULL,error_message='COVER_TERMINATED' WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND authorization_delegation_id=? AND authorization_subject_id=? AND status NOT IN ('SUCCESS','FAILED','CANCELLED','SKIPPED')",id,tenant,row.get("attempt_no"),row.get("original_target_delegate_id"),row.get("original_target_subject_id"));
  jdbc.update("UPDATE scheduling_task_history SET status='CANCELLED',end_time=COALESCE(end_time,CURRENT_TIMESTAMP(6)),duration_ms=COALESCE(duration_ms,TIMESTAMPDIFF(MICROSECOND,start_time,CURRENT_TIMESTAMP(6))/1000),error_message='COVER_TERMINATED' WHERE task_instance_id=? AND tenant_id <=> ? AND attempt_no=? AND status NOT IN ('SUCCESS','FAILED','CANCELLED')",id,tenant,row.get("attempt_no"));
  jdbc.update("UPDATE scheduling_execution_lease SET valid_until_micros=0 WHERE instance_id=? AND epoch=?",id,row.get("target_lease_epoch"));
 }
 /** Reconciliation may confirm exit, but it never invents authority or renews original consent. */
 @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000,initialDelay=5000,scheduler="handlerControlScheduler")
 public void reconcile(){
  var pending=jdbc.queryForList("SELECT id,tenant_id FROM scheduling_cover_target WHERE phase IN ('WAITING_EXIT','MANAGED') ORDER BY id LIMIT 32");
  for(var candidate:pending){long id=number(candidate,"id");Long tenant=candidate.get("tenant_id")==null?null:number(candidate,"tenant_id");
   try{tx.executeWithoutResult(transaction->{
    var row=ownedTarget(id,tenant);require(id,tenant,DelegationAuthority.Stage.CHECKPOINT);var target=instance(number(row,"target_instance_id"),tenant);
    if(Boolean.TRUE.equals(target.get("execution_active")))return;
    if(row.get("handler_control_id")!=null){
     var controls=jdbc.queryForList("SELECT phase FROM scheduling_handler_control WHERE id=? AND tenant_id <=> ? AND cover_target_id=? FOR UPDATE",row.get("handler_control_id"),tenant,id);
     if(controls.size()!=1||!"TERMINATED".equals(controls.getFirst().get("phase")))return;
    }else{require(id,tenant,DelegationAuthority.Stage.FINAL_COMMIT);cancelPlain(row,tenant);}
    require(id,tenant,DelegationAuthority.Stage.FINAL_COMMIT);
    jdbc.update("UPDATE scheduling_cover_target SET phase='DONE' WHERE id=? AND phase IN ('WAITING_EXIT','MANAGED')",id);
    jdbc.update("UPDATE scheduling_cover_batch b SET phase='DONE' WHERE b.id=? AND NOT EXISTS(SELECT 1 FROM scheduling_cover_target t WHERE t.batch_id=b.id AND t.phase<>'DONE')",row.get("batch_id"));
   });}catch(RuntimeException denied){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Cover receipt remains fenced id={} failureType={}",id,denied.getClass().getSimpleName());}
  }
 }
}
