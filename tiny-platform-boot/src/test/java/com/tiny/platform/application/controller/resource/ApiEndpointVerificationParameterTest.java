package com.tiny.platform.application.controller.resource;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ApiEndpointVerificationParameterTest {
    @Test void missingActionIsSafeBadRequestAndValidActionStillUsesAuthorization() throws Exception {
        var service=mock(PbacCarrierAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("test:item:read","item",Set.of("item.read"),new AttributeSchema(Map.of()))));
        var mvc=MockMvcBuilders.standaloneSetup(new ApiEndpointController(service,mock(PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE)),registry))
                .setControllerAdvice(new OAuthServerExceptionHandler()).build();
        mvc.perform(get("/sys/api-endpoints/11/operation-verification"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40002))
                .andExpect(jsonPath("$.detail").value("缺少必填请求参数"));
        verifyNoInteractions(service);
        when(service.operationVerification(11,"test:item:read")).thenReturn(OperationVerification.Requirement.absent("test:item:read"));
        mvc.perform(get("/sys/api-endpoints/11/operation-verification").param("action","test:item:read"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.action").value("test:item:read"));
        when(service.operationVerification(11,"test:item:read")).thenThrow(new AccessDeniedException("denied"));
        mvc.perform(get("/sys/api-endpoints/11/operation-verification").param("action","test:item:read"))
                .andExpect(status().isForbidden());
        verify(service,times(2)).operationVerification(11,"test:item:read");
    }
}
