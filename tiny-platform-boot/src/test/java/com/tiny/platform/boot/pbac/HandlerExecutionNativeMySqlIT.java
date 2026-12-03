package com.tiny.platform.boot.pbac;

import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** Real owned-schema native authority and persistent Handler transport protocol, with no personal dev database. */
class HandlerExecutionNativeMySqlIT extends SchedulingDelegatedGraphMySqlIT {
 private HandlerFixture submitted(JobHandler handler){
  var fixture=nativeHandler(handler);
  jdbc.update("DELETE FROM scheduling_handler_execution WHERE instance_id=?",fixture.instance().getId());
  new TaskExecutionGuard(jdbc).active(fixture.instance(),true);
  fixture.execution().submit(fixture.instance(),SchedulingExecutionContext.builder().build(),"owned-handler",handler,Map.of("value",1));
  return fixture;
 }
 private JobHandler callback(AtomicReference<JobHandler.Invocation> received,JobHandler.Observation result){
  return new JobHandler(){
   public Capabilities capabilities(){return new Capabilities(Mode.HTTP,ResultMode.CALLBACK,false,false);}
   public Observation submit(Invocation invocation,Map<String,Object> params){received.set(invocation);return result;}
  };
 }
 private String phase(HandlerFixture f){return jdbc.queryForObject("SELECT phase FROM scheduling_handler_execution WHERE instance_id=?",String.class,f.instance().getId());}
 @Test void nativeAcceptedTransportDoesNotReleaseExecutionOccupancy(){
  var received=new AtomicReference<JobHandler.Invocation>();var f=submitted(callback(received,JobHandler.Observation.accepted("owned-remote")));
  assertEquals("ACCEPTED",phase(f));assertNotNull(received.get());
  assertTrue(new TaskExecutionGuard(jdbc).active(f.instance()));
  assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=?",String.class,f.instance().getId()));
 }
 @Test void nativeUncertainTransportKeepsTheOriginalCapabilityAndOccupancy(){
  var f=submitted(new JobHandler(){public Capabilities capabilities(){return new Capabilities(Mode.HTTP,ResultMode.CALLBACK,false,false);}public Observation submit(Invocation invocation,Map<String,Object> params)throws Exception{throw new java.io.IOException("uncertain transport");}});
  assertEquals("UNKNOWN",phase(f));assertTrue(new TaskExecutionGuard(jdbc).active(f.instance()));
  assertNotNull(jdbc.queryForObject("SELECT authorization_lease FROM scheduling_handler_execution WHERE instance_id=?",String.class,f.instance().getId()));
 }
 @Test void nativeCallbackIsAttemptTenantAndCapabilityBound(){
  var received=new AtomicReference<JobHandler.Invocation>();var f=submitted(callback(received,JobHandler.Observation.accepted("owned-remote")));var i=received.get();
  assertFalse(f.execution().callback(f.instance().getId(),2,null,i.callbackToken(),JobHandler.Observation.success("wrong attempt")));
  assertFalse(f.execution().callback(f.instance().getId(),1,9L,i.callbackToken(),JobHandler.Observation.success("wrong scope")));
  assertFalse(f.execution().callback(f.instance().getId(),1,null,"invalid",JobHandler.Observation.success("wrong capability")));
  assertEquals("ACCEPTED",phase(f));
  assertTrue(f.execution().callback(f.instance().getId(),1,null,i.callbackToken(),JobHandler.Observation.success("owned result")));
  assertEquals("SUCCESS",phase(f));assertTrue(new TaskExecutionGuard(jdbc).active(f.instance()));
  assertFalse(jdbc.queryForObject("SELECT consumed FROM scheduling_handler_execution WHERE instance_id=?",Boolean.class,f.instance().getId()));
 }
 @Test void nativeCallbackAfterOriginalSourceRegrantCannotPublishAResult(){
  var received=new AtomicReference<JobHandler.Invocation>();var f=submitted(callback(received,JobHandler.Observation.accepted("owned-remote")));
  jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");
  assertThrows(RuntimeException.class,()->f.execution().callback(f.instance().getId(),1,null,received.get().callbackToken(),JobHandler.Observation.success("revived")));
  assertEquals("ACCEPTED",phase(f));assertTrue(new TaskExecutionGuard(jdbc).active(f.instance()));
 }
 @Test void nativeUnrequestedPauseCannotBecomeSuccessOrReleaseTheMutex(){
  var f=submitted(new JobHandler(){public Capabilities capabilities(){return new Capabilities(Mode.BEAN,ResultMode.SYNC,false,false);}public Observation submit(Invocation invocation,Map<String,Object> params)throws Exception{throw new JobPausedException();}});
  new TaskExecutionGuard(jdbc).active(f.instance(),false);
  assertEquals("UNKNOWN",phase(f));assertTrue(new TaskExecutionGuard(jdbc).active(f.instance()));
 }
 @Test void nativeLogChannelKeepsTenantAttemptAndCredentialBoundaries(){
  var f=nativeHandler();var logs=new SchedulingExecutionLogStore(jdbc);
  logs.append(f.instance().getId(),1,null,"OUTPUT","access_token=owned-secret, value=42");
  logs.append(f.instance().getId(),2,null,"OUTPUT","another attempt");
  logs.append(f.instance().getId(),1,99L,"OUTPUT","another tenant");
  var events=logs.read(f.instance().getId(),1,null,0);assertEquals(1,events.size());
  assertFalse(events.getFirst().get("message").toString().contains("owned-secret"));
  assertTrue(logs.read(f.instance().getId(),1,99L,0).isEmpty());
  assertTrue(logs.read(f.instance().getId(),1,null,Long.parseLong(events.getFirst().get("id").toString())).isEmpty());
 }
 @Test void nativeHandlerRejectsAChangedExecutionTenant(){
  var f=nativeHandler();assertThrows(SecurityException.class,()->f.execution().submit(f.instance(),SchedulingExecutionContext.builder().executionTenantId(99L).build(),"owned-handler",callback(new AtomicReference<>(),JobHandler.Observation.accepted("x")),Map.of("value",1)));assertEquals("RUNNING",phase(f));
 }
 @Test void nativePlainExecutorRejectsAChangedOriginalActorBeforeCallingTheExecutor(){
  var f=nativeHandler();var invoked=new java.util.concurrent.atomic.AtomicBoolean();var executor=nativePlainExecutor((context,params)->{invoked.set(true);return "wrong actor";});
  assertThrows(SecurityException.class,()->executor.execute(SchedulingExecutionContext.builder().userId("99").build(),f.instance()));assertFalse(invoked.get());
 }
 @Test void nativeHandlerRejectsAChangedRegisteredHandlerObject(){
  var f=nativeHandler();assertThrows(SecurityException.class,()->f.execution().submit(f.instance(),SchedulingExecutionContext.builder().build(),"owned-handler",callback(new AtomicReference<>(),JobHandler.Observation.accepted("x")),Map.of("value",1)));assertEquals("RUNNING",phase(f));
 }
 @Test void nativeHandlerRejectsChangedFixedBusinessParameters(){
  var f=nativeHandler();assertThrows(SecurityException.class,()->f.execution().submit(f.instance(),SchedulingExecutionContext.builder().build(),"owned-handler",callback(new AtomicReference<>(),JobHandler.Observation.accepted("x")),Map.of("value",2)));assertEquals("RUNNING",phase(f));
 }
 @Test void nativeRegisteredPlainExecutorReceivesTheFixedActorScopeAndParameters(){
  var f=nativeHandler();var executor=nativePlainExecutor((context,params)->{assertEquals("7",context.getUserId());assertEquals("7",context.getUsername());assertNull(context.getExecutionTenantId());assertEquals("PLATFORM",com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType());assertEquals(1,params.get("value"));return "owned result";});
  var result=executor.execute(f.instance());assertTrue(result.isSuccess());assertEquals("owned result",result.getResult());assertEquals("PLATFORM",com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType());
 }
 @Test void nativePlainExecutorCannotPublishAfterOriginalSourceRegrant(){
  var f=nativeHandler();var executor=nativePlainExecutor((context,params)->{jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");jdbc.update("UPDATE role_assignment SET status='ACTIVE' WHERE id=1");return "unpublished private result";});
  var result=executor.execute(f.instance());assertFalse(result.isSuccess());assertNull(result.getResult());
 }

}
