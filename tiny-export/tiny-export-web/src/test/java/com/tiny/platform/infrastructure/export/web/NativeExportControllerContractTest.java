package com.tiny.platform.infrastructure.export.web;
import com.tiny.platform.infrastructure.export.core.*;
import com.tiny.platform.accesscontrol.adapter.web.pbac.*;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Actual standalone MVC, async listener and executor contracts; production-chain/final SQL PEP are separate. */
class NativeExportControllerContractTest {
 NativeExportConfirmation confirmation;NativeExportCommands commands;ScheduledExecutorService timers;MockMvc mvc;List<Runnable> queued;Clock clock=Clock.fixed(Instant.parse("2026-10-08T00:00:00Z"),ZoneOffset.UTC);UUID job=UUID.fromString("12345678-1234-1234-1234-123456789abc");
 @BeforeEach void setup(){confirmation=mock(NativeExportConfirmation.class);commands=mock(NativeExportCommands.class);timers=Executors.newSingleThreadScheduledExecutor();queued=new ArrayList<>();mvc=MockMvcBuilders.standaloneSetup(new ExportController(confirmation,commands,queued::add,timers,clock)).setControllerAdvice(new InputAdvice(),new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new PbacAuthorizationExceptionHandler()).build();when(confirmation.commit(any(),any())).thenReturn(new NativeExportCommands.Submitted(job,"TENANT",11L,7L,"PENDING",clock.instant().plusSeconds(300)));}
 @AfterEach void close(){timers.shutdownNow();}
 @org.springframework.web.bind.annotation.RestControllerAdvice static class InputAdvice {@org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class) @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST) void invalid(){}}
 String json(){return "{\"previewId\":\""+job+"\",\"commandId\":\""+job+"\"}";}
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.EnumSource(NativeExportCommands.Mode.class)
 void automaticPreparationReturnsTheServerDecision(NativeExportCommands.Mode selected) throws Exception {
     when(confirmation.prepareAuto(any())).thenReturn(new NativeExportConfirmation.Prepared(
         job, job, selected, "a".repeat(64), "b".repeat(64), "1", clock.instant().plusSeconds(30)));
     String body = preparation().replaceFirst("\\{", "{\"delivery\":\"AUTO\",");
     mvc.perform(post("/export/prepare/async").contentType("application/json").content(body))
         .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value(selected.name()));
     verify(confirmation).prepareAuto(any());
     verifyNoMoreInteractions(confirmation);
     verifyNoInteractions(commands);
 }
 @Test void automaticPreparationRejectsCallerSelectedModeAndReportedRowCount() throws Exception {
     for (String fields : List.of("\"delivery\":\"SYNC\",", "\"delivery\":\"AUTO\",\"rowCount\":1,")) {
         String body = preparation().replaceFirst("\\{", "{" + fields);
         mvc.perform(post("/export/prepare/async").contentType("application/json").content(body))
             .andExpect(status().isBadRequest());
     }
     verifyNoInteractions(confirmation, commands);
 }
 @Test void manualDeliveryReturnsValidationProblemBeforePreparingExport() throws Exception {
     var productionMvc = MockMvcBuilders.standaloneSetup(
             new ExportController(confirmation, commands, queued::add, timers, clock))
         .setControllerAdvice(new OAuthServerExceptionHandler(), new PbacAuthorizationExceptionHandler())
         .build();
     String body = preparation().replaceFirst("\\{", "{\"delivery\":\"MANUAL\",");
     productionMvc.perform(post("/export/prepare/async").contentType("application/json").content(body))
         .andExpect(status().isBadRequest())
         .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
         .andExpect(jsonPath("$.status").value(400))
         .andExpect(jsonPath("$.code").value(40001));
     verifyNoInteractions(confirmation, commands);
 }
 @Test void capacityRejectionReturnsTheConfiguredLimitsWithNoPermissionError() throws Exception {
     when(confirmation.prepareAuto(any())).thenThrow(new NativeExportCapacityExceeded(1_000_000,25_000_000));
     String body = preparation().replaceFirst("\\{", "{\"delivery\":\"AUTO\",");
     mvc.perform(post("/export/prepare/async").contentType("application/json").content(body))
             .andExpect(status().is(422))
             .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
             .andExpect(jsonPath("$.error").value("export_capacity_exceeded"))
             .andExpect(jsonPath("$.maxTotalRows").value(1_000_000))
             .andExpect(jsonPath("$.maxValueCells").value(25_000_000));
     verifyNoInteractions(commands);
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(strings = {"/export/sync", "/export/async"})
 void oversizedDelegationProofReturnsInternalProblemBeforeExecution(String path) throws Exception {
     when(confirmation.commit(any(), any())).thenThrow(
             new com.tiny.platform.identityaccess.application.port.DelegationAuthority.ProofBudgetExceeded());
     try (var trace = org.slf4j.MDC.putCloseable("traceId", "test-trace")) {
         mvc.perform(post(path).contentType("application/json").content(json()))
                 .andExpect(status().isInternalServerError())
                 .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                 .andExpect(header().string("Cache-Control", "no-store"))
                 .andExpect(jsonPath("$.error").value("export_delegation_proof_too_large"))
                 .andExpect(jsonPath("$.traceId").value("test-trace"));
     }
     assertTrue(queued.isEmpty());
     verifyNoInteractions(commands);
 }
 @Test void capacityGrowthBeforeOutputReturnsTheSameProblemInsteadOfAFile() throws Exception {
     doThrow(new NativeExportCapacityExceeded(100_000,2_500_000)).when(commands).execute(job);
     var call = mvc.perform(post("/export/sync").contentType("application/json").content(json())).andReturn();
     queued.getFirst().run();
     status().is(422).match(call);
     jsonPath("$.error").value("export_capacity_exceeded").match(call);
     assertEquals("application/problem+json", call.getResponse().getContentType());
 }
 String preparation(){return "{\"commandId\":\""+job+"\",\"expectedActorId\":\"7\",\"expectedScopeType\":\"TENANT\",\"expectedScopeId\":\"11\",\"request\":{\"fileName\":\"owned\",\"pageSize\":16,\"sheets\":[{\"name\":\"users\",\"dataset\":\"user\",\"filters\":{},\"columns\":[{\"title\":\"Username\",\"field\":\"username\",\"children\":[],\"metadata\":{}}],\"aggregate\":null,\"options\":{}}]}}";}
 @Test void asynchronousSubmitReturnsStableActorExactScopeAndNoStore()throws Exception{mvc.perform(post("/export/async").contentType("application/json").content(json())).andExpect(status().isAccepted()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.subjectId").value("7")).andExpect(jsonPath("$.scopeId").value("11")).andExpect(jsonPath("$.taskId").value(job.toString()));verify(confirmation).commit(eq(NativeExportCommands.Mode.ASYNC),argThat(c->c.commandId().equals(job)&&c.previewId().equals(job)));assertTrue(queued.isEmpty());}
 @Test void strictCommitRejectsOldRequestAndNumericOrUnknownIdentityBeforePort()throws Exception{for(String bad:List.of(preparation(),json().replace("\""+job+"\"","7"),json().replace("\"previewId\":","\"subjectId\":\"8\",\"previewId\":"))){mvc.perform(post("/export/async").contentType("application/json").content(bad)).andExpect(status().isBadRequest());}verifyNoInteractions(confirmation,commands);}
 @Test void preparationReturnsImmutableEvidenceWithoutCreatingOrExecutingJob()throws Exception{when(confirmation.prepare(any())).thenReturn(new NativeExportConfirmation.Prepared(job,job,NativeExportCommands.Mode.ASYNC,"a".repeat(64),"b".repeat(64),"1",clock.instant().plusSeconds(300)));mvc.perform(post("/export/prepare/async").contentType("application/json").content(preparation())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.previewId").value(job.toString())).andExpect(jsonPath("$.releaseEpoch").value("1"));verify(confirmation).prepare(argThat(i->i.expected().expectedActorId().equals("7")&&i.expected().expectedScopeId().equals("11")&&i.mode()==NativeExportCommands.Mode.ASYNC));verifyNoMoreInteractions(confirmation);verifyNoInteractions(commands);}
 @Test void preparationRejectsNumericIdentityAndUnregisteredRequestFields()throws Exception{for(String bad:List.of(preparation().replace("\"expectedActorId\":\"7\"","\"expectedActorId\":7"),preparation().replace("\"dataset\":\"user\"","\"dataset\":\"user\",\"provider\":\"legacy\""),preparation().replace("\"pageSize\":16","\"pageSize\":\"16\""),preparation().replace("\"TENANT\"","\"PLATFORM\""))){mvc.perform(post("/export/prepare/async").contentType("application/json").content(bad)).andExpect(status().isBadRequest());}verifyNoInteractions(confirmation,commands);}
 @Test void stalePreviewIsRejectedBeforeGeneration()throws Exception{when(confirmation.commit(any(),any())).thenThrow(new org.springframework.security.access.AccessDeniedException("Original preview no longer current"));mvc.perform(post("/export/async").contentType("application/json").content(json())).andExpect(status().isForbidden());verifyNoInteractions(commands);}
 @Test void timeoutCancelsQueuedSynchronousGenerationBeforeWorkerExecutes()throws Exception{var result=mvc.perform(post("/export/sync").contentType("application/json").content(json())).andExpect(request().asyncStarted()).andReturn();var context=(MockAsyncContext)result.getRequest().getAsyncContext();assertEquals(1,queued.size());for(var listener:context.getListeners())listener.onTimeout(new jakarta.servlet.AsyncEvent(context));queued.getFirst().run();verify(confirmation).commit(any(),any());verify(commands).finishDelivery(job,null,true,false);verifyNoMoreInteractions(commands);assertTrue(((Future<?>)queued.getFirst()).isCancelled());}
 @Test void transportErrorCancelsQueuedServletGeneration()throws Exception{var result=mvc.perform(post("/export/sync").contentType("application/json").content(json())).andExpect(request().asyncStarted()).andReturn();var context=(MockAsyncContext)result.getRequest().getAsyncContext();for(var listener:context.getListeners())listener.onError(new jakarta.servlet.AsyncEvent(context));queued.getFirst().run();verify(confirmation).commit(any(),any());verify(commands).finishDelivery(job,null,true,false);verifyNoMoreInteractions(commands);assertTrue(((Future<?>)queued.getFirst()).isCancelled());}
 @Test void downloadTimeoutUsesOriginalFiniteCertificateAndCancelsQueuedTransfer()throws Exception{UUID certificate=UUID.randomUUID();when(commands.prepareDownload(job)).thenReturn(new NativeExportCommands.Download(job,certificate,"owned.xlsx",16,clock.instant().plusSeconds(120)));var result=mvc.perform(get("/export/task/"+job+"/download")).andExpect(request().asyncStarted()).andReturn();var context=(MockAsyncContext)result.getRequest().getAsyncContext();assertEquals(60_000,context.getTimeout());for(var listener:context.getListeners())listener.onTimeout(new jakarta.servlet.AsyncEvent(context));queued.getFirst().run();verify(commands).prepareDownload(job);verify(commands).finishDelivery(eq(job),any(UUID.class),eq(false),eq(false));verifyNoMoreInteractions(commands);}
 @Test void boundedResponseExecutorRejectsWithoutExecutingAndReturnsNoStore429()throws Exception{var rejected=MockMvcBuilders.standaloneSetup(new ExportController(confirmation,commands,r->{throw new RejectedExecutionException();},timers,clock)).build();var result=rejected.perform(post("/export/sync").contentType("application/json").content(json())).andReturn();assertEquals(429,result.getResponse().getStatus());assertEquals("no-store",result.getResponse().getHeader("Cache-Control"));verify(confirmation).commit(any(),any());verify(commands).finishDelivery(job,null,true,false);verifyNoMoreInteractions(commands);}
 @Test void infrastructureGenerationFailureIs500NotPolicy403()throws Exception{doThrow(new IllegalStateException("audit-unavailable")).when(commands).execute(job);var result=mvc.perform(post("/export/sync").contentType("application/json").content(json())).andReturn();queued.getFirst().run();assertEquals(500,result.getResponse().getStatus());assertEquals("no-store",result.getResponse().getHeader("Cache-Control"));verify(confirmation).commit(any(),any());verify(commands).execute(job);verify(commands).finishDelivery(job,null,true,false);verifyNoMoreInteractions(commands);}
 @Test void synchronousTransferAfterNinetySecondsKeepsTheOriginalServletTimeout() throws Exception {
     var now = new java.util.concurrent.atomic.AtomicReference<>(clock.instant());
     var advancingClock = mock(Clock.class);
     when(advancingClock.instant()).thenAnswer(call -> now.get());
     doAnswer(call -> {
         now.set(now.get().plusSeconds(90));
         return null;
     }).when(commands).execute(job);
     UUID certificateId = UUID.randomUUID();
     when(commands.prepareSubmittedDownload(job)).thenAnswer(call ->
             new NativeExportCommands.Download(job, certificateId, "owned.xlsx", 1, now.get().plusSeconds(60)));
     var request = new MockHttpServletRequest();
     request.setAsyncSupported(true);
     var response = mock(jakarta.servlet.http.HttpServletResponse.class);
     var stream = mock(jakarta.servlet.ServletOutputStream.class);
     when(response.getOutputStream()).thenReturn(stream);
     when(stream.isReady()).thenReturn(true);
     doAnswer(call -> {
         var output = call.getArgument(1, NativeExportOutput.class);
         output.write(new byte[]{42}, new NativeExportOutput.Checkpoint(now.get(), now.get().plusSeconds(5), 1));
         output.finish();
         return null;
     }).when(commands).transfer(any(), any());

     var controller = new ExportController(confirmation, commands, queued::add, timers, advancingClock);
     controller.sync(Map.of("previewId", job.toString(), "commandId", job.toString()), request, response);
     var context = request.getAsyncContext();
     assertEquals(300_000L, context.getTimeout());
     queued.getFirst().run();

     // The container measures setTimeout from startAsync, including generation time.
     assertEquals(300_000L, context.getTimeout());
     verify(stream).write(any(byte[].class), eq(0), eq(1));
     verify(commands).finishDelivery(job, certificateId, true, true);
 }
 @Test void finalOutputTimerCancelsAndCompletesWithoutRecordingVerifiedFinish() throws Exception {
     var now = new java.util.concurrent.atomic.AtomicReference<>(clock.instant());
     var advancingClock = mock(Clock.class);
     when(advancingClock.instant()).thenAnswer(call -> now.get());
     var async = mock(jakarta.servlet.AsyncContext.class);
     var stream = mock(jakarta.servlet.ServletOutputStream.class);
     var scheduler = mock(ScheduledExecutorService.class);
     var timer = mock(ScheduledFuture.class);
     doReturn(timer).when(scheduler).schedule(any(Runnable.class), eq(60_000L), eq(TimeUnit.MILLISECONDS));
     var verifiedFinish = mock(Runnable.class);
     Instant until = now.get().plusSeconds(60);
     var output = new ServletNativeExportOutput(async, stream, advancingClock, until, scheduler, verifiedFinish);
     var deadline = org.mockito.ArgumentCaptor.forClass(Runnable.class);
     verify(scheduler).schedule(deadline.capture(), eq(60_000L), eq(TimeUnit.MILLISECONDS));
     verify(async, never()).setTimeout(anyLong());
     verify(stream).setWriteListener(output);

     now.set(until);
     deadline.getValue().run();
     var cancelled = assertThrows(java.io.IOException.class, output::finish);
     assertEquals("Native export final output deadline expired", cancelled.getCause().getMessage());
     verify(async).complete();
     verify(timer).cancel(false);
     verifyNoInteractions(verifiedFinish);
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.CsvSource({"true,true","false,true","true,false","false,false"})
 void servletResponseRecordsTheExactOutcome(boolean synchronous, boolean delivered) throws Exception {
     UUID certificateId = UUID.randomUUID();
     var certificate = new NativeExportCommands.Download(job,certificateId,"owned.xlsx",delivered ? 1 : 2,clock.instant().plusSeconds(30));
     when(commands.prepareDownload(job)).thenReturn(certificate);
     when(commands.prepareSubmittedDownload(job)).thenReturn(certificate);
     doAnswer(call -> {
         var output = call.getArgument(1, NativeExportOutput.class);
         output.write(new byte[]{42}, new NativeExportOutput.Checkpoint(
                 clock.instant(), clock.instant().plusSeconds(5), 1));
         if (delivered) {
             output.finish();
         } else {
             var failure = new java.io.IOException("Transport disconnected during output");
             output.cancel(failure);
             throw failure;
         }
         return null;
     }).when(commands).transfer(eq(certificate),any());
     var request = new MockHttpServletRequest();
     request.setAsyncSupported(true);
     var bytes = new java.io.ByteArrayOutputStream();
     var response = new MockHttpServletResponse() {
         private final jakarta.servlet.ServletOutputStream output = new DelegatingServletOutputStream(bytes) {
             @Override public void setWriteListener(jakarta.servlet.WriteListener listener) { }
         };
         @Override public jakarta.servlet.ServletOutputStream getOutputStream() { return output; }
     };
     var controller = new ExportController(confirmation,commands,queued::add,timers,clock);
     if (synchronous) controller.sync(Map.of("previewId",job.toString(),"commandId",job.toString()),request,response);
     else controller.download(job.toString(),request,response);
     assertTrue(request.isAsyncStarted());
     queued.getFirst().run();
     assertArrayEquals(new byte[]{42},bytes.toByteArray());
     verify(commands).finishDelivery(job,certificateId,synchronous,delivered);
     verify(commands,never()).finishDelivery(eq(job),any(),eq(synchronous),eq(!delivered));
     assertFalse(((Future<?>)queued.getFirst()).isCancelled());
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(strings={"/export/sync","/export/async"})
 void retainedFileCapacityIs429BeforeAnyExportIsStarted(String path) throws Exception {
     when(confirmation.commit(any(),any())).thenThrow(new NativeExportRetentionCapacityExceeded(
             NativeExportRetentionCapacityExceeded.Reason.RETAINED_JOB_LIMIT));
     mvc.perform(post(path).contentType("application/json").content(json()))
             .andExpect(status().isTooManyRequests())
             .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
             .andExpect(jsonPath("$.error").value("export_retention_capacity_exhausted"));
     verifyNoInteractions(commands);
 }
 @Test void expiredCertificateCannotScheduleOrTransfer()throws Exception{when(commands.prepareDownload(job)).thenReturn(new NativeExportCommands.Download(job,UUID.randomUUID(),"owned.xlsx",16,clock.instant()));var result=mvc.perform(get("/export/task/"+job+"/download")).andReturn();assertEquals(403,result.getResponse().getStatus());assertTrue(queued.isEmpty());verify(commands).prepareDownload(job);verify(commands).finishDelivery(eq(job),any(UUID.class),eq(false),eq(false));verifyNoMoreInteractions(commands);}
}
