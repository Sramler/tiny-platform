package com.tiny.platform.infrastructure.export.web;
import com.tiny.platform.infrastructure.export.core.*;
import com.tiny.platform.infrastructure.export.demo.NativeDemoUsageController;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class NativeDemoSourceControllerContractTest {
 @Test void missingSourceIs403ForReadPreparationAndCommit() throws Exception {
  var commands=mock(NativeDemoUsageCommands.class);var confirmations=mock(NativeDemoUsageConfirmation.class);
  var mvc=MockMvcBuilders.standaloneSetup(new NativeDemoUsageController(commands,confirmations)).setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler()).build();
  when(commands.list(anyMap(),anyInt(),anyInt())).thenThrow(new AccessDeniedException("Current native demo authorization source required"));
  when(confirmations.prepare(any())).thenThrow(new AccessDeniedException("Current native demo authorization source required"));
  when(confirmations.commit(anyString(),any())).thenThrow(new AccessDeniedException("Current native demo authorization source required"));
  mvc.perform(get("/demo/export-usage")).andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"));
  for(String verb:List.of("create","update","delete")) {
   mvc.perform(post("/demo/export-usage/prepare/"+verb).contentType("application/json").content("{\"commandId\":\"12345678-1234-1234-1234-123456789abc\",\"input\":{},\"expectedActorId\":\"1481\",\"expectedScopeType\":\"PLATFORM\",\"expectedScopeId\":null}")).andExpect(status().isForbidden());
   mvc.perform(post("/demo/export-usage/commit/"+verb).contentType("application/json").content("{\"commandId\":\"12345678-1234-1234-1234-123456789abc\",\"previewId\":\"22345678-1234-1234-1234-123456789abc\"}")).andExpect(status().isForbidden());
  }
 }
}
