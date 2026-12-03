package com.tiny.platform.application.controller.role;

import com.tiny.platform.identityaccess.application.service.GrantConditionCommands;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GrantConditionControllerTest {
    @Test void invalidCeilingTargetReturnsBadRequestWithoutRetry() throws Exception {
        var commands=mock(GrantConditionCommands.class);
        when(commands.write(eq(1040L),eq(21722L),any())).thenThrow(new IllegalArgumentException("Only independent grant authority can configure ceilings"));
        MockMvcBuilders.standaloneSetup(new GrantConditionController(commands)).build()
            .perform(put("/sys/roles/1040/permission-grants/21722").contentType("application/json").content(new tools.jackson.databind.json.JsonMapper().writeValueAsString(java.util.Map.of("commandId","12345678-1234-1234-1234-123456789abc","expectedRevision","0","conditionDocument","{}","grantLimitsDocument","{}"))))           .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.code").value("INVALID_GRANT_CONFIGURATION"));
        verify(commands,times(1)).write(eq(1040L),eq(21722L),any());
    }
    @Test void malformedBatchIsRejectedBeforeService() throws Exception {
        var commands=mock(GrantConditionCommands.class);
        MockMvcBuilders.standaloneSetup(new GrantConditionController(commands)).build()
            .perform(put("/sys/roles/1040/permission-grants").contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_GRANT_CONFIGURATION"));
        verifyNoInteractions(commands);
    }
}
