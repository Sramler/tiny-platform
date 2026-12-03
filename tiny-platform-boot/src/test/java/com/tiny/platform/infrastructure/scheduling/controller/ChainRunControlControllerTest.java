package com.tiny.platform.infrastructure.scheduling.controller;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
class ChainRunControlControllerTest {
    @Test void acceptedCommandDoesNotClaimPauseCompleted()throws Exception {
        var operations=mock(com.tiny.platform.infrastructure.scheduling.service.ChainRunControlOperations.class);
        when(operations.command(eq(1L),eq(2L),eq("pause"),any())).thenReturn(new JdbcChainRunControlOperations.View("3","PAUSING",false,1,"RUNNING"));
        var mvc=MockMvcBuilders.standaloneSetup(new ChainRunControlController(operations)).build();
        mvc.perform(post("/scheduling/chain/1/run/2/control/pause").contentType("application/json").content("{\"commandId\":\"80211b79-0db9-4c51-a5f3-36c4a4cfd602\",\"expectedVersion\":\"0\",\"reason\":\"maintenance\"}"))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.phase").value("PAUSING")).andExpect(jsonPath("$.version").value("3")).andExpect(header().string("Cache-Control","no-store"));
    }
    @Test void malformedCommandsAndRetiredPathCannotReachFinalPort()throws Exception {
        var operations=mock(com.tiny.platform.infrastructure.scheduling.service.ChainRunControlOperations.class);var mvc=MockMvcBuilders.standaloneSetup(new ChainRunControlController(operations)).build();
        for(String body:List.of("{}","{\"commandId\":\"80211b79-0db9-4c51-a5f3-36c4a4cfd602\",\"expectedVersion\":0,\"reason\":\"maintenance\"}","{\"commandId\":\"80211b79-0db9-4c51-a5f3-36c4a4cfd602\",\"expectedVersion\":\"0\",\"reason\":\"maintenance\",\"action\":\"TERMINATE\"}"))
            mvc.perform(post("/scheduling/chain/1/run/2/control/pause").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/scheduling/chain/1/run/2/control").contentType("application/json").content("{}")).andExpect(status().isMethodNotAllowed());verifyNoInteractions(operations);
    }
}
