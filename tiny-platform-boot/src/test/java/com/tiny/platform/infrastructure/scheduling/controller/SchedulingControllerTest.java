package com.tiny.platform.infrastructure.scheduling.controller;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;
class SchedulingControllerTest {
 private SchedulingRuntimeQueries queries;
 @BeforeEach void setup(){queries=mock(SchedulingRuntimeQueries.class);}
    @Nested
    class NativeRuntimeHttp {
        @Test void delegatesCompleteCommandBodyAndRejectsMissingBody() throws Exception {
            var commands=mock(com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeCommands.class);
            var http=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new SchedulingRuntimeCommandController(commands)).build();
            var result=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands.Result("91","0","task-instance");
            String body="{\"commandId\":\"00000000-0000-4000-8000-000000000001\",\"expectedTaskRevision\":\"0\"}";
            when(commands.execute("task-trigger",1L,null,null,body)).thenReturn(result);
            http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/scheduling/task/1/trigger").contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            verify(commands).execute("task-trigger",1L,null,null,body);
            http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/scheduling/task/1/trigger").contentType("application/json")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        }
        @Test void retiresImplicitRunAndBareIdAliases() throws Exception {
            var commands=mock(com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeCommands.class);
            var http=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new SchedulingController(queries),new SchedulingRuntimeCommandController(commands)).build();
            for(String suffix:List.of("stop","retry","node/5/trigger","node/5/retry","node/5/pause","node/5/resume"))http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/scheduling/chain/3/"+suffix).contentType("application/json").content("{}")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
            verifyNoInteractions(commands,queries);
            assertThat(SchedulingController.class.getDeclaredMethods()).noneMatch(method->method.isAnnotationPresent(org.springframework.web.bind.annotation.PostMapping.class));
        }
    }

 @Test void usesLosslessIdentifiersAndQueryPagination(){var controller=new SchedulingController(queries);var page=new SchedulingRuntimeQueries.Page(List.of(Map.of("id","9007199254740993")),"1",0,10);when(queries.instances(new SchedulingRuntimeQueries.Instances("9007199254740993",null,null,null,null,null,null,null,null),0,10)).thenReturn(page);assertSame(page,controller.listTaskRuns("9007199254740993",0,10));verify(queries).instances(new SchedulingRuntimeQueries.Instances("9007199254740993",null,null,null,null,null,null,null,null),0,10);}
}
