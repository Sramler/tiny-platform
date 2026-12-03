package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoPrepareEnvelopeContractTest {
 @Test void realPrepareDtoAcceptsTopLevelAuthenticationExpectation() throws Exception {
  var mapper=new ObjectMapper();
  var json=getClass().getResourceAsStream("/workload-generation-prepare.json");assertNotNull(json);
  var dto=mapper.readValue(json,NativeDemoUsageController.Prepare.class);
  var confirmations=mock(NativeDemoUsageConfirmation.class);
  new NativeDemoUsageController(mock(NativeDemoUsageCommands.class),confirmations).prepare("generate",dto);
  var captured=org.mockito.ArgumentCaptor.forClass(NativeDemoUsageConfirmation.Intent.class);
  verify(confirmations).prepare(captured.capture());
  assertEquals("1481",captured.getValue().expected().expectedActorId());
  assertEquals("generate",captured.getValue().verb());assertEquals(2,captured.getValue().input().get("rowsPerDay"));
 }
 @Test void internalIntentShapeIsNotTheHttpEnvelope(){
  assertThrows(RuntimeException.class,()->new ObjectMapper().readValue("{\"commandId\":\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa\",\"verb\":\"generate\",\"input\":{},\"expected\":{}}",NativeDemoUsageController.Prepare.class));
 }
 @Test void generateResponseExposesServerPlanWithoutChangingPreviewDeadline(){
  var mapper=new ObjectMapper();var dto=mapper.readValue(getClass().getResourceAsStream("/workload-generation-prepare.json"),NativeDemoUsageController.Prepare.class);
  var confirmations=mock(NativeDemoUsageConfirmation.class);var command=java.util.UUID.randomUUID();var expiry=java.time.Instant.parse("2026-11-17T00:05:00Z");
  var plan=new NativeDemoUsageConfirmation.GenerationPlan(java.util.UUID.randomUUID(),command,"TEST-ONLY",2,"13","14","2".repeat(64),"3".repeat(64));
  var prepared=new NativeDemoUsageConfirmation.Prepared(java.util.UUID.randomUUID(),command,"generate","0".repeat(64),"1".repeat(64),"17",expiry,plan);
  when(confirmations.prepare(any())).thenReturn(prepared);
  var response=new NativeDemoUsageController(mock(NativeDemoUsageCommands.class),confirmations).prepare("generate",dto);
  assertSame(prepared,response);var json=mapper.readTree(mapper.writeValueAsString(response));
  assertEquals("13",json.path("generationPlan").path("firstRowId").asText());assertEquals(2,json.path("generationPlan").path("expectedRows").asLong());
  assertNotEquals(json.path("inputHash").asText(),json.path("generationPlan").path("inputHash").asText());
  assertEquals(expiry,prepared.expiresAt());assertFalse(json.path("generationPlan").has("authority"));assertFalse(json.path("generationPlan").has("credential"));
 }
 @Test void planCannotBeAttachedToOtherVerbOrDifferentCommand(){
  var command=java.util.UUID.randomUUID();var plan=new NativeDemoUsageConfirmation.GenerationPlan(java.util.UUID.randomUUID(),command,"TEST",2,"13","14","2".repeat(64),"3".repeat(64));
  assertThrows(IllegalArgumentException.class,()->new NativeDemoUsageConfirmation.Prepared(java.util.UUID.randomUUID(),command,"update","0".repeat(64),"1".repeat(64),"17",java.time.Instant.now(),plan));
  assertThrows(IllegalArgumentException.class,()->new NativeDemoUsageConfirmation.Prepared(java.util.UUID.randomUUID(),java.util.UUID.randomUUID(),"generate","0".repeat(64),"1".repeat(64),"17",java.time.Instant.now(),plan));
  assertThrows(IllegalArgumentException.class,()->new NativeDemoUsageConfirmation.GenerationPlan(java.util.UUID.randomUUID(),command,"TEST",2,"13","15","2".repeat(64),"3".repeat(64)));
  assertNull(new NativeDemoUsageConfirmation.Prepared(java.util.UUID.randomUUID(),command,"update","0".repeat(64),"1".repeat(64),"17",java.time.Instant.now()).generationPlan());
 }
}
