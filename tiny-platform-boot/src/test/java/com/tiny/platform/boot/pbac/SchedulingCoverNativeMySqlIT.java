package com.tiny.platform.boot.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
/** Actual native consent, original source, target batching and physical cleanup in owned InnoDB schema. */
class SchedulingCoverNativeMySqlIT extends SchedulingDelegatedGraphMySqlIT {
 private SchedulingService scheduling(){return (SchedulingService)ReflectionTestUtils.getField(this,"service");}
 private TaskWorkerService worker(){return (TaskWorkerService)ReflectionTestUtils.getField(this,"worker");}
 private SchedulingCoverCoordinator covers(){return (SchedulingCoverCoordinator)ReflectionTestUtils.getField(this,"cover");}
 private void grantCover(){
  jdbc.update("INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permission WHERE permission_code=?",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
  jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT rp.id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code=?",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
 }
 private void declaredCover(){jdbc.update("UPDATE scheduling_task SET block_strategy='COVER',concurrency_policy='SINGLETON' WHERE id=10");ReflectionTestUtils.setField(worker(),"taskExecutionGuard",new TaskExecutionGuard(jdbc));}
 @Test void independentCoverCancelsPendingTargetsAndAllowsReplacementReservation(){
  var older=scheduling().triggerTask(10L);grantCover();declaredCover();var newer=scheduling().triggerTask(10L);
  assertTrue(worker().reserveTask(newer));
  assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,older.getId()));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target WHERE authorization_delegation_id IS NOT NULL",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_control",Integer.class));
  covers().reconcile();assertEquals("DONE",jdbc.queryForObject("SELECT phase FROM scheduling_cover_batch",String.class));
 }
 @Test void independentCoverRejectsOverBudgetWithoutCancellingAnyTarget(){
  for(int i=0;i<17;i++)scheduling().triggerTask(10L);
  grantCover();declaredCover();var newer=scheduling().triggerTask(10L);
  assertThrows(RuntimeException.class,()->worker().reserveTask(newer));
  assertEquals(18,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE status='PENDING'",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_batch",Integer.class));
 }
 @Test void independentCoverSourceRegrantCannotReviveAcceptedControl(){
  var older=nativeHandler();jdbc.update("UPDATE scheduling_task_instance SET execution_active=TRUE WHERE id=?",older.instance().getId());
  grantCover();declaredCover();var newer=scheduling().triggerTask(10L);
  assertFalse(worker().reserveTask(newer));
  assertEquals("REQUESTED",jdbc.queryForObject("SELECT phase FROM scheduling_handler_control",String.class));
  jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
  older.controls().reconcile();covers().reconcile();
  assertEquals("REQUESTED",jdbc.queryForObject("SELECT phase FROM scheduling_handler_control",String.class));
  assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,older.instance().getId()));
  assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=?",Boolean.class,older.instance().getId()));
 }
 @Test void independentCoverWaitsForConfirmedPhysicalExitAndUsesExactScope(){
  var acknowledged=new java.util.concurrent.atomic.AtomicBoolean();var calls=new java.util.concurrent.atomic.AtomicInteger();
  JobControlHandler handler=new JobControlHandler(){
   public Capabilities capabilities(){return new Capabilities(Mode.BEAN,ResultMode.SYNC,false,false);}
   public ControlCapabilities controlCapabilities(){return new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,true,"v1",TerminationMode.COOPERATIVE_CANCEL,ConfirmationMode.QUERY);}
   public Observation submit(Invocation invocation,java.util.Map<String,Object> params){return Observation.accepted("owned");}
   public ControlObservation requestPause(Command c){throw new UnsupportedOperationException();}
   public ControlObservation resume(Command c,Invocation i,Checkpoint p){throw new UnsupportedOperationException();}
   public ControlObservation requestTermination(Command c){assertEquals("PLATFORM",com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType());assertNull(com.tiny.platform.core.oauth.tenant.TenantContext.getActiveTenantId());calls.incrementAndGet();return new ControlObservation(c.commandId(),c.execution(),ControlPhase.ACCEPTED,null,"owned-cover");}
   public ControlObservation observeControl(Command c){return new ControlObservation(c.commandId(),c.execution(),acknowledged.get()?ControlPhase.TERMINATED:ControlPhase.IN_PROGRESS,null,"owned-cover");}
  };
  var older=nativeHandler(handler);older.instance().setPhysicalExecutionEpoch(1L);
  jdbc.update("UPDATE scheduling_handler_execution SET local_exited=FALSE WHERE instance_id=?",older.instance().getId());jdbc.update("UPDATE scheduling_task_instance SET execution_active=TRUE WHERE id=?",older.instance().getId());
  grantCover();declaredCover();var newer=scheduling().triggerTask(10L);assertFalse(worker().reserveTask(newer));
  com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(42L);com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("TENANT");com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(42L);
  older.controls().reconcile();assertEquals(1,calls.get());assertEquals(42L,com.tiny.platform.core.oauth.tenant.TenantContext.getActiveTenantId());assertEquals("TENANT",com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType());
  com.tiny.platform.core.oauth.tenant.TenantContext.clear();com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("PLATFORM");
  acknowledged.set(true);older.controls().reconcile();assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=?",Boolean.class,older.instance().getId()));assertFalse(worker().reserveTask(newer));
  new TaskExecutionGuard(jdbc).active(older.instance(),false);older.controls().reconcile();covers().reconcile();
  assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,older.instance().getId()));assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=?",Boolean.class,older.instance().getId()));assertTrue(worker().reserveTask(newer));
 }

 @Test void independentCoverDeniesOneTargetWithoutPartiallyCancellingTheOther(){
  var first=scheduling().triggerTask(10L);var second=scheduling().triggerTask(10L);grantCover();
  var condition=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Any(java.util.List.of(
   new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("kind"))),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text("ROOT")),
   new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("instanceId"))),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text(first.getId().toString()))));
  String encoded=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8);
  jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE p.permission_code=?",encoded,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
  declaredCover();var newer=scheduling().triggerTask(10L);assertThrows(RuntimeException.class,()->worker().reserveTask(newer));
  for(var target:java.util.List.of(first,second))assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,target.getId()));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_batch",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_control",Integer.class));
 }
 @Test void independentCoverCannotControlAChangedPhysicalEpoch(){
  var older=nativeHandler();jdbc.update("UPDATE scheduling_task_instance SET execution_active=TRUE WHERE id=?",older.instance().getId());grantCover();declaredCover();var newer=scheduling().triggerTask(10L);assertFalse(worker().reserveTask(newer));
  jdbc.update("UPDATE scheduling_handler_execution SET execution_epoch=execution_epoch+1 WHERE instance_id=?",older.instance().getId());
  older.controls().reconcile();covers().reconcile();assertEquals("REQUESTED",jdbc.queryForObject("SELECT phase FROM scheduling_handler_control",String.class));assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,older.instance().getId()));assertThrows(RuntimeException.class,()->worker().reserveTask(newer));
 }

 @Test void automaticCoverUsesExplicitConsentAfterInteractiveAuthenticationExpires(){
  var old=scheduling().triggerTask(10L);grantCover();declaredCover();
  var clock=(java.time.Clock)ReflectionTestUtils.getField(this,"clock");var until=clock.instant().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
  jdbc.update("UPDATE scheduling_task SET auto_schedule_enabled=TRUE,schedule_type='FIX_RATE',schedule_config='5',next_trigger_at=?,execution_authority_until=? WHERE id=10",java.time.LocalDateTime.now(),java.time.LocalDateTime.ofInstant(until,java.time.ZoneOffset.UTC));
  var transaction=(org.springframework.transaction.support.TransactionTemplate)ReflectionTestUtils.getField(this,"tx");var authority=(SchedulingInstanceAuthorization)ReflectionTestUtils.getField(this,"authorization");
  transaction.executeWithoutResult(status->authority.establishSchedule(10,null,7,java.util.UUID.randomUUID(),true,until));
  ReflectionTestUtils.invokeMethod(clock,"advance",3601L);org.springframework.security.core.context.SecurityContextHolder.clearContext();
  scheduling().fireScheduledTask(10L,null);
  Long id=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_task_instance",Long.class);var repository=(com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository)ReflectionTestUtils.getField(this,"instances");var next=repository.findById(id).orElseThrow();
  assertTrue(worker().reserveTask(next));assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,old.getId()));
  ReflectionTestUtils.invokeMethod(clock,"advance",90000L);assertThrows(RuntimeException.class,()->worker().reserveTask(next));
 }

 @RepeatedTest(3) void independentCoverRealClockSupportedTargetBatchMustCommit(){
  for(int index=0;index<SchedulingCoverCoordinator.MAX_TARGETS;index++)scheduling().triggerTask(10L);grantCover();declaredCover();var newer=scheduling().triggerTask(10L);
  var statements=(java.util.concurrent.atomic.AtomicLong)ReflectionTestUtils.getField(this,"sqlStatementCount");statements.set(0);long start=System.nanoTime();
  assertTrue(worker().reserveTask(newer));long elapsed=(System.nanoTime()-start)/1000000;long count=statements.get();
  assertEquals(16,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE status='CANCELLED'",Integer.class));assertEquals(16,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target WHERE authorization_delegation_id IS NOT NULL",Integer.class));
  System.out.println("PBAC_COVER_REAL_CLOCK targets=16 outcome=COMMITTED elapsed_ms="+elapsed+" sql_statements="+count);
 }
 @Test void independentCoverFinalAuditFailureRollsBackEarlierTargetEffects(){
  var first=scheduling().triggerTask(10L);var second=scheduling().triggerTask(10L);grantCover();declaredCover();var newer=scheduling().triggerTask(10L);
  int originalDelegations=jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class);
  ((java.util.concurrent.atomic.AtomicInteger)ReflectionTestUtils.getField(this,"coverTargetAuditsBeforeFailure")).set(3);
  assertThrows(RuntimeException.class,()->worker().reserveTask(newer));
  assertEquals(0,((java.util.concurrent.atomic.AtomicInteger)ReflectionTestUtils.getField(this,"coverTargetAuditsBeforeFailure")).get());
  for(var target:java.util.List.of(first,second))assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,target.getId()));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_batch",Integer.class));assertEquals(originalDelegations,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
 }
 @Test void independentCoverSelfSourceCannotCancelAnotherNativeSubmitter(){
  var own=scheduling().triggerTask(10L);
  jdbc.update("INSERT INTO `user`(id,user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) VALUES(8,'pbac_8','pbac_8',TRUE,TRUE,TRUE,TRUE,0)");jdbc.update("INSERT INTO platform_user_profile(user_id,status) VALUES(8,'ACTIVE')");
  jdbc.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES(2,'USER',8,1,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
  var previous=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();SchedulingTaskInstance other;
  var principal=new com.tiny.platform.core.oauth.model.SecurityUser(8L,null,"pbac_8","",java.util.List.of(),true,true,true,true);
  var now=((java.time.Clock)ReflectionTestUtils.getField(this,"clock")).instant();
  try(var scope=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(OwnedNativeAuthenticationFixture.originalIssuer(jdbc,8L,null,(java.time.Clock)ReflectionTestUtils.getField(this,"clock"),java.util.Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),now.plusSeconds(300)))){
   org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,java.util.List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_PASSWORD").issuedAt(now).build(),org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(now).build())));
   other=scheduling().triggerTask(10L);
  }finally{org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(previous);}
  assertEquals(8L,other.getAuthorizationSubjectId());grantCover();
  var condition=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("createdBy"))),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text("7"));
  String encoded=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8);
  jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE p.permission_code=?",encoded,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true))){case "false" -> Set.of("tenant.scheduling.task.cover"); case "true" -> Set.of("platform.scheduling.task.cover"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));
  declaredCover();var newer=scheduling().triggerTask(10L);assertThrows(RuntimeException.class,()->worker().reserveTask(newer));
  for(var target:java.util.List.of(own,other))assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,target.getId()));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_target",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_cover_batch",Integer.class));
 }

}
