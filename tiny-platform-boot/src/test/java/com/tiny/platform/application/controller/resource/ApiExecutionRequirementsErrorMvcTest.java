package com.tiny.platform.application.controller.resource;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;
import com.tiny.platform.accesscontrol.adapter.web.pbac.CarrierConflictExceptionHandler;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.InvalidConfiguration;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Actual resource controller and actual ordered advices; business authorization remains in the service. */
class ApiExecutionRequirementsErrorMvcTest {
    private static final String DETAIL="接口补充访问要求与实际执行检查不一致（identity.global.password.reset）；请保留完整前置条件，不要添加部署未执行的权限条件";
    private static MockMvc mvc(RuntimeException failure) {
        // Match ApiEndpointVerificationParameterTest: only these final service doubles use inline mocking.
        var service=mock(PbacCarrierAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        doThrow(failure).when(service).requirements(eq(CarrierKind.API_ENDPOINT),eq(22004L),any(ResourceRequirements.class));
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("test:item:read","item",Set.of("item.read"),new AttributeSchema(Map.of()))));
        return MockMvcBuilders.standaloneSetup(new ApiEndpointController(service,mock(PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE)),registry))
            .setControllerAdvice(new OAuthServerExceptionHandler(),new CarrierConflictExceptionHandler()).build();
    }
    @Test void expectedConfigurationRejectionIsBadRequestWithOriginalActionableDetail()throws Exception {
        mvc(new InvalidConfiguration(DETAIL)).perform(request()).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400)).andExpect(jsonPath("$.detail").value(DETAIL))
            .andExpect(jsonPath("$.code").value("INVALID_RESOURCE_CONFIGURATION"))
            .andExpect(header().string("Cache-Control","no-store"));
    }
    @Test void anUnclassifiedIllegalArgumentRemainsAnInternalError()throws Exception {
        mvc(new IllegalArgumentException("Deployment registry drift")).perform(request())
            .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.status").value(500));
    }
    @Test void infrastructureFailureRemainsAnInternalError()throws Exception {
        mvc(new org.springframework.dao.DataAccessResourceFailureException("Repository unavailable")).perform(request())
            .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.status").value(500));
    }
    @Test void authorizationDenialStillUsesForbidden()throws Exception {
        mvc(new AccessDeniedException("No current source")).perform(request()).andExpect(status().isForbidden());
    }
    @Test void explicitConflictStillPreservesItsStatusAndDetail()throws Exception {
        mvc(new ResponseStatusException(HttpStatus.CONFLICT,"资源版本已变化")).perform(request())
            .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value("资源版本已变化"));
    }
    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(){
        return put("/sys/api-endpoints/22004/requirements").contentType(MediaType.APPLICATION_JSON)
            .content("{\"expectedRevision\":\"1\",\"values\":[{\"requiredPermissionId\":21928,\"group\":0,\"negated\":false},{\"requiredPermissionId\":21927,\"group\":0,\"negated\":false},{\"requiredPermissionId\":20733,\"group\":0,\"negated\":false}]}");
    }
}
