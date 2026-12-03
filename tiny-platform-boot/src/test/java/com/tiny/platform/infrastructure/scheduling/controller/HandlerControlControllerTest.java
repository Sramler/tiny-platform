package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import com.tiny.platform.infrastructure.scheduling.service.HandlerControlService;
import com.tiny.platform.infrastructure.scheduling.service.HandlerResultDispositionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class HandlerControlControllerTest {
 @Test void controlReadUsesFinalNativeLogAuthorityAndKeepsLosslessVersion()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> provider=mock(ObjectProvider.class);
  when(queries.withLogAccess(anyString(),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());
  var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,provider,mock(ObjectProvider.class))).build();
  mvc.perform(get("/scheduling/execution-log/9007199254740993/control")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value("0"));verify(queries).withLogAccess(eq("9007199254740993"),any());
 }
 @Test void rejectsImplicitNumericRevisionAndUnknownControlFieldsBeforeMutation()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> provider=mock(ObjectProvider.class);var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,provider,mock(ObjectProvider.class))).build();
  String base="{\"commandId\":\"bdfe573f-9ed7-408c-89d4-2f149582e849\",\"action\":\"PAUSE\",\"expectedVersion\":0,\"reason\":\"maintenance\"}";
  mvc.perform(post("/scheduling/execution-log/1/control").contentType("application/json").content(base)).andExpect(status().isBadRequest());
  mvc.perform(post("/scheduling/execution-log/1/control").contentType("application/json").content(base.replace("\"expectedVersion\":0","\"expectedVersion\":\"0\",\"subjectId\":\"7\""))).andExpect(status().isBadRequest());verifyNoInteractions(provider);
 }
 @Test void acceptsOnlyCompleteExplicitDispositionAndKeepsObjectDenial403()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> provider=mock(ObjectProvider.class);
  ObjectProvider<HandlerResultDispositionService> administrative=mock(ObjectProvider.class);var service=mock(HandlerResultDispositionService.class);when(administrative.getIfAvailable()).thenReturn(service);
  var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,provider,administrative)).setControllerAdvice(new Denials()).build();
  String body="{\"commandId\":\"bdfe573f-9ed7-408c-89d4-2f149582e849\",\"action\":\"DISCARD_RESULT\",\"resultDisposition\":\"DISCARD_AND_ISOLATE\",\"expectedVersion\":\"0\",\"reason\":\"administrative disposition\",\"expectedAttempt\":\"1\",\"expectedExecutionEpoch\":\"2\",\"expectedReconcileRevision\":\"3\",\"expectedResultDigest\":\""+"a".repeat(64)+"\"}";
  var user=new com.tiny.platform.core.oauth.model.SecurityUser(7L,null,"test",null,java.util.List.of(),java.util.Set.of(),true,true,true,true,"v1");org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(user,null,java.util.List.of()));
  try{
   doThrow(new org.springframework.security.access.AccessDeniedException("chain scope unavailable")).when(service).discard(eq(916L),isNull(),any());
   mvc.perform(post("/scheduling/execution-log/916/control").contentType("application/json").content(body)).andExpect(status().isForbidden());verify(service).discard(eq(916L),isNull(),any());verifyNoInteractions(provider,queries);
   clearInvocations(service);
   for(String invalid:java.util.List.of(body.replace("DISCARD_AND_ISOLATE","TERMINATE_REMOTE"),body.replace("\"expectedAttempt\":\"1\"","\"expectedAttempt\":1"),body.replace("DISCARD_RESULT","PAUSE"),body.replace("DISCARD_RESULT","TERMINATE"),body.replace("\"expectedExecutionEpoch\":\"2\"","\"expectedExecutionEpoch\":\"0\"")))mvc.perform(post("/scheduling/execution-log/916/control").contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
   verifyNoInteractions(service);
  }finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
 }
 @Test void disabledPhysicalControlStillReturnsAdministrativeSnapshotAfterLogPep()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> physical=mock(ObjectProvider.class);
  ObjectProvider<HandlerResultDispositionService> administrative=mock(ObjectProvider.class);var service=mock(HandlerResultDispositionService.class);when(administrative.getIfAvailable()).thenReturn(service);
  when(queries.withLogAccess(eq("916"),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());
  var result=new HandlerControlService.Status(false,false,"12","NONE","2",1,"SUCCESS",true,com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlCapabilities.unsupported(),java.util.List.of(),"执行控制未启用",null,new HandlerResultDispositionService.PendingResult(true,"a".repeat(64),"3",null,null,true,"configured:result:discard"));
  when(service.status(eq(916L),isNull(),any(HandlerControlService.Status.class))).thenReturn(result);
  var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,physical,administrative)).setControllerAdvice(new Denials()).build();
  mvc.perform(get("/scheduling/execution-log/916/control")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.supported").value(false)).andExpect(jsonPath("$.allowedActions").isEmpty()).andExpect(jsonPath("$.version").value("12")).andExpect(jsonPath("$.pendingResult.eligible").value(true)).andExpect(jsonPath("$.pendingResult.requiredAction").value("configured:result:discard"));
  var order=inOrder(queries,administrative,service);order.verify(queries).withLogAccess(eq("916"),any());order.verify(administrative).getIfAvailable();order.verify(service).status(eq(916L),isNull(),argThat((HandlerControlService.Status value)->!value.enabled()&&!value.supported()&&value.allowedActions().isEmpty()));
  clearInvocations(queries,physical,administrative,service);
  when(queries.withLogAccess(eq("916"),any())).thenThrow(new org.springframework.security.access.AccessDeniedException("Log object denied"));
  mvc.perform(get("/scheduling/execution-log/916/control")).andExpect(status().isForbidden());verifyNoInteractions(physical,administrative,service);
 }
 @Test void administrativeSelectorCannotEnterThePhysicalControlProtocol()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> physical=mock(ObjectProvider.class);ObjectProvider<HandlerResultDispositionService> administrative=mock(ObjectProvider.class);
  var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,physical,administrative)).build();
  mvc.perform(post("/scheduling/execution-log/916/control").contentType("application/json").content("{\"commandId\":\"bdfe573f-9ed7-408c-89d4-2f149582e849\",\"action\":\"DISCARD_RESULT\",\"expectedVersion\":\"0\",\"reason\":\"incomplete disposition\"}")).andExpect(status().isBadRequest());
  verifyNoInteractions(queries,physical,administrative);
 }
 @Test void physicalTerminationKeepsItsIndependentServiceAndNeverCallsDisposition()throws Exception{
  var queries=mock(SchedulingRuntimeQueries.class);ObjectProvider<HandlerControlService> physical=mock(ObjectProvider.class);ObjectProvider<HandlerResultDispositionService> administrative=mock(ObjectProvider.class);var service=mock(HandlerControlService.class);when(physical.getIfAvailable()).thenReturn(service);
  when(service.command(eq(916L),isNull(),any(),eq("7"))).thenReturn(HandlerControlService.Status.unavailable(true,"physical fixture"));
  var mvc=MockMvcBuilders.standaloneSetup(new HandlerControlController(queries,physical,administrative)).build();
  var user=new com.tiny.platform.core.oauth.model.SecurityUser(7L,null,"test",null,java.util.List.of(),java.util.Set.of(),true,true,true,true,"v1");org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(user,null,java.util.List.of()));
  try{
   mvc.perform(post("/scheduling/execution-log/916/control").contentType("application/json").content("{\"commandId\":\"bdfe573f-9ed7-408c-89d4-2f149582e849\",\"action\":\"TERMINATE\",\"expectedVersion\":\"0\",\"reason\":\"physical termination\"}")).andExpect(status().isAccepted());
   verify(service).command(eq(916L),isNull(),argThat(request->request.action()==com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.TERMINATE),eq("7"));verifyNoInteractions(administrative,queries);
  }finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
 }
 @org.springframework.web.bind.annotation.RestControllerAdvice static class Denials {
  @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
  org.springframework.http.ResponseEntity<Void> reject(){return org.springframework.http.ResponseEntity.status(403).build();}
 }

}
