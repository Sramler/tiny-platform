package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.application.controller.menu.MenuController;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CarrierConflictExceptionHandlerTest {
    @Test void referencedCarrierReturnsConflictInsteadOfInternalError() throws Exception {
        var admin=mock(PbacMenuAdministration.class);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT,"请先解除接口关联后再删除")).when(admin).delete(7L);
        var mvc=MockMvcBuilders.standaloneSetup(new MenuController(admin,null))
            .setControllerAdvice(new CarrierConflictExceptionHandler()).build();
        mvc.perform(delete("/sys/menus/7")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.detail").value("请先解除接口关联后再删除"));
    }
}
