package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class SchedulingControllerMockMvcTest {
 @Test void serializesLosslessRevisionAndRejectsInvalidPagination()throws Exception{var queries=mock(SchedulingRuntimeQueries.class);var http=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new SchedulingController(queries)).build();when(queries.run("10","9007199254740993")).thenReturn(Map.of("id","9007199254740993","revision","9007199254740995"));http.perform(get("/scheduling/chain/10/run/9007199254740993")).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value("9007199254740995"));when(queries.runs(new SchedulingRuntimeQueries.Runs(null,null,null,null,null,null),-1,10)).thenThrow(new IllegalArgumentException("page"));http.perform(get("/scheduling/chain/runs").param("page","-1")).andExpect(status().isBadRequest());}
 @Test void retiredBareBodyMutationIsAbsent()throws Exception{var queries=mock(SchedulingRuntimeQueries.class);var http=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new SchedulingController(queries)).build();http.perform(post("/scheduling/chain/10/trigger")).andExpect(status().isNotFound());verifyNoInteractions(queries);}
}
