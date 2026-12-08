package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Actual Jackson3 confirmation protocol; final current-source SQL and actual main chain are separate. */
class NativeDemoUsageControllerTest {
 NativeDemoUsageCommands commands;NativeDemoUsageConfirmation confirmations;MockMvc mvc;UUID command=UUID.fromString("12345678-1234-1234-1234-123456789abc");
 @BeforeEach void setup(){commands=mock(NativeDemoUsageCommands.class);confirmations=mock(NativeDemoUsageConfirmation.class);mvc=MockMvcBuilders.standaloneSetup(new NativeDemoUsageController(commands,confirmations)).setControllerAdvice(new InputAdvice()).build();}
 @org.springframework.web.bind.annotation.RestControllerAdvice static class InputAdvice{@org.springframework.web.bind.annotation.ExceptionHandler(IllegalArgumentException.class) @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST) void invalid(){}}
 @Test void editListCannotSelectArbitraryActionsOrFallBackToRead()throws Exception {
  mvc.perform(get("/demo/export-usage").param("purpose","delete")).andExpect(status().isBadRequest());
  mvc.perform(get("/demo/export-usage").param("purpose","edit","view")).andExpect(status().isBadRequest());
  verifyNoInteractions(commands);
  mvc.perform(get("/demo/export-usage").param("purpose","edit").param("productCode","OWNED")).andExpect(status().isOk());
  verify(commands).listForEdit(Map.of("productCode","OWNED"),0,10);verifyNoMoreInteractions(commands);
 }
 @Test void editCandidatesCannotSelectAnotherBusinessAction()throws Exception {
  mvc.perform(get("/demo/export-usage/edit-candidates").param("purpose","view")).andExpect(status().isBadRequest());
  mvc.perform(get("/demo/export-usage/edit-candidates").param("page","0","1")).andExpect(status().isBadRequest());
  verifyNoInteractions(commands);
  when(commands.editCandidates(Map.of("productCode","OWNED"),0,10)).thenReturn(new NativeDemoUsageCommands.Page(0,List.of()));
  mvc.perform(get("/demo/export-usage/edit-candidates").param("productCode","OWNED")).andExpect(status().isOk());
  verify(commands).editCandidates(Map.of("productCode","OWNED"),0,10);verifyNoMoreInteractions(commands);
 }
 @Test void editFormUsesEditAuthorityPortAndKeepsIndependentReadSeparate()throws Exception {
  when(commands.readForEdit("1")).thenReturn(Optional.of(new NativeDemoUsageCommands.Row("1","3",Map.of("productCode","OWNED"))));
  mvc.perform(get("/demo/export-usage/1/edit")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.revision").value("3"));
  verify(commands).readForEdit("1");verify(commands,never()).read(anyString());verifyNoInteractions(confirmations);
 }
 @Test void readsOnlyRequestedBoundApprovalDiagram() throws Exception {
  when(commands.approvalDiagram("1","round-1")).thenReturn(Optional.of(
      new com.tiny.platform.infrastructure.export.core.DemoUsageApprovalWorkflow.Diagram("approval:1:1",1,"<definitions/>")));
  mvc.perform(get("/demo/export-usage/1").param("approvalInstanceId","round-1"))
      .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
      .andExpect(jsonPath("$.bpmnXml").value("<definitions/>")).andExpect(jsonPath("$.version").value(1));
  mvc.perform(get("/demo/export-usage/1").param("approvalInstanceId","other-round")).andExpect(status().isNotFound());
  mvc.perform(get("/demo/export-usage/1").param("approvalInstanceId","round-1","round-2")).andExpect(status().isBadRequest());
  verify(commands,never()).read(anyString());
 }
 @Test void stringIdsRevisionsRemainExactAboveJavascriptSafeIntegerAndPrivate()throws Exception{when(commands.read("9007199254740993")).thenReturn(Optional.of(new NativeDemoUsageCommands.Row("9007199254740993","9007199254740994",Map.of("productCode","OWNED"))));mvc.perform(get("/demo/export-usage/9007199254740993")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.id").value("9007199254740993")).andExpect(jsonPath("$.revision").value("9007199254740994"));}
 @Test void unknownAuthorityAndCoercedCommandsFailBeforeOwner()throws Exception{for(String body:List.of("{\"commandId\":7,\"previewId\":\""+command+"\"}","{\"commandId\":\""+command+"\",\"previewId\":7}","{\"commandId\":\""+command+"\",\"previewId\":\""+command+"\",\"activeTenantId\":11}")){mvc.perform(post("/demo/export-usage/commit/delete").contentType("application/json").content(body)).andExpect(status().isBadRequest());}verifyNoInteractions(commands,confirmations);}
 @Test void allTenantSelectionAndDuplicatePaginationQueriesAreRejected()throws Exception{mvc.perform(get("/demo/export-usage").param("activeTenantId","11")).andExpect(status().isBadRequest());mvc.perform(get("/demo/export-usage").param("page","0","1")).andExpect(status().isBadRequest());verifyNoInteractions(commands,confirmations);}
 @Test void generationAcceptsOnlyTheFixedPreviewAndNeverDirectGeneration()throws Exception{when(confirmations.commit(eq("generate"),any())).thenReturn(new NativeDemoUsageConfirmation.Committed(null,new NativeDemoUsageCommands.GenerationSubmitted(command,"1","PENDING",10,0,Instant.parse("2026-10-09T08:00:00Z"))));String body="{\"commandId\":\""+command+"\",\"previewId\":\""+command+"\"}";mvc.perform(post("/demo/export-usage/commit/generate").contentType("application/json").content(body)).andExpect(status().isAccepted()).andExpect(jsonPath("$.generation.status").value("PENDING"));verify(confirmations).commit(eq("generate"),argThat(value->value.previewId().equals(command)&&value.commandId().equals(command)));verifyNoInteractions(commands);mvc.perform(post("/demo/export-usage/generate").contentType("application/json").content(body)).andExpect(status().isNotFound());}
 @Test void retiredClearRoutesDoNotForwardToBulkDelete() throws Exception {
  mvc.perform(post("/demo/export-usage/prepare/clear")).andExpect(status().isNotFound());
  mvc.perform(post("/demo/export-usage/commit/clear")).andExpect(status().isNotFound());
  verifyNoInteractions(commands, confirmations);
 }
 @Test void preparationPassesOnlyTypedAssertionsAndImmutableIntent()throws Exception{when(confirmations.prepare(any())).thenReturn(new NativeDemoUsageConfirmation.Prepared(command,command,"bulk-delete","a".repeat(64),"b".repeat(64),"9",Instant.parse("2026-10-09T08:00:00Z")));String body="{\"commandId\":\""+command+"\",\"expectedActorId\":\"7\",\"expectedScopeType\":\"TENANT\",\"expectedScopeId\":\"11\",\"input\":{\"targets\":[{\"id\":\"1\",\"revision\":\"2\"}]}}";mvc.perform(post("/demo/export-usage/prepare/bulk-delete").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.sourceHash").value("b".repeat(64)));verify(confirmations).prepare(argThat(value->value.verb().equals("bulk-delete")&&value.expected().expectedScopeId().equals("11")));reset(confirmations);mvc.perform(post("/demo/export-usage/prepare/bulk-delete").contentType("application/json").content(body.replace("\"expectedActorId\":\"7\"","\"expectedActorId\":7"))).andExpect(status().isBadRequest());mvc.perform(post("/demo/export-usage/commit/bulk-delete")).andExpect(status().isBadRequest());verifyNoInteractions(commands,confirmations);}
 @Test void resultIsPrivateReadOnlyAndReturnsOnlyTheMinimalHistoricalReceipt()throws Exception{
  when(confirmations.result("create",command)).thenReturn(new NativeDemoUsageConfirmation.Result(command,"create",NativeDemoUsageConfirmation.ResultStatus.APPLIED,new NativeDemoUsageCommands.Receipt(command.toString(),"1",List.of("41"))));
  mvc.perform(get("/demo/export-usage/commands/create/"+command+"/result")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.status").value("APPLIED")).andExpect(jsonPath("$.mutation.affectedIds[0]").value("41")).andExpect(jsonPath("$.input").doesNotExist()).andExpect(jsonPath("$.previewId").doesNotExist());
  verify(confirmations).result("create",command);verifyNoMoreInteractions(confirmations);verifyNoInteractions(commands);
 }
 @Test void resultRejectsOtherVerbsAndNoncanonicalCommands()throws Exception{
  mvc.perform(get("/demo/export-usage/commands/delete/"+command+"/result")).andExpect(status().isNotFound());
  mvc.perform(get("/demo/export-usage/commands/create/NOT-A-UUID/result")).andExpect(status().isBadRequest());
  mvc.perform(post("/demo/export-usage/commands/create/"+command+"/result")).andExpect(status().isMethodNotAllowed());verifyNoInteractions(commands,confirmations);
 }

 @Test void reservationNeverCreatesPreviewOrExecutesGeneration()throws Exception {
  String body="{\"commandId\":\""+command+"\",\"input\":{\"productCode\":\"OWNED\",\"firstDate\":\"2026-11-17\",\"days\":1,\"rowsPerDay\":2},\"expectedActorId\":\"7\",\"expectedScopeType\":\"PLATFORM\",\"expiresAt\":\"2026-11-17T12:00:00Z\"}";
  mvc.perform(post("/demo/export-usage/reserve/generate").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  verify(confirmations).reserveGeneration(argThat(v->v.commandId().equals(command)&&v.input().get("productCode").equals("OWNED")&&v.expiresAt().equals(Instant.parse("2026-11-17T12:00:00Z"))));
  verifyNoMoreInteractions(confirmations);verifyNoInteractions(commands);
 }
 @Test void reservationRecoveryAndCancellationRemainSeparateFromCommit()throws Exception {
  mvc.perform(get("/demo/export-usage/reserve/generate/"+command)).andExpect(status().isOk());
  verify(confirmations).generationReservation(command);
  String body="{\"commandId\":\""+command+"\",\"expectedActorId\":\"7\",\"expectedScopeType\":\"PLATFORM\"}";
  mvc.perform(post("/demo/export-usage/reservations/generate/"+command+"/cancel").contentType("application/json").content(body)).andExpect(status().isOk());
  verify(confirmations).cancelGenerationReservation(argThat(v->v.jobId().equals(command)&&v.commandId().equals(command)));
  verifyNoMoreInteractions(confirmations);verifyNoInteractions(commands);
 }
}
