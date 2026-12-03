package com.tiny.platform.application.controller.idempotent.controller;
import com.tiny.platform.application.idempotent.pbac.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class IdempotentConsoleControllerTest {
    @Test void retiredMetricsAliasHasNoHttpHandler() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new IdempotentConsoleController(mock(PbacIdempotentConsole.class))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/console/metrics"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void strictBatchRejectsPartialCoercionAndLegacyRetryAlias() {
        var mapper=new tools.jackson.databind.ObjectMapper();
        for(String body:java.util.List.of("{\"ids\":[1,2.5]}","{\"ids\":[1,\"2\"]}","{\"ids\":[1,1]}","{\"ids\":[0]}","{\"ids\":[1],\"extra\":true}"))
            assertThrows(Exception.class,()->mapper.readValue(body,IdempotentConsoleCommands.Batch.class));
        assertThrows(Exception.class,()->mapper.readValue("{\"id\":123}",IdempotentConsoleCommands.Retry.class));
        assertEquals(java.util.List.of(1L,2L),mapper.readValue("{\"ids\":[2,1]}",IdempotentConsoleCommands.Batch.class).values());
    }
}
