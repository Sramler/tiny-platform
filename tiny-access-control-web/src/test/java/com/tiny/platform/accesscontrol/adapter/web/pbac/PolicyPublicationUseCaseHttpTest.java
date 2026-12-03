package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase;
import com.tiny.platform.application.controller.pbac.PolicyPublicationController;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PolicyPublicationUseCaseHttpTest {
    @Test void publicContractPreservesStringLongsAndImmutableProjectionCollections() {
        long large = 9007199254740993L;
        var proposal = new PolicyPublicationUseCase.Proposal("proposal", large, "digest", large, "PENDING",
                "created", "expires", "{}", large, Set.of("view"), large);
        var mapper = new ObjectMapper();
        var json = mapper.readTree(mapper.writeValueAsString(proposal));
        for (String field : List.of("baseEpoch", "proposedBy", "approvedEpoch", "policyEpoch")) {
            assertTrue(json.get(field).isString(), field);
            assertEquals(Long.toString(large), json.get(field).asString(), field);
        }
        var page = new PolicyPublicationUseCase.ProposalPage(List.of(proposal), 0, 20, Set.of("propose"), large);
        var pageJson = mapper.readTree(mapper.writeValueAsString(page));
        assertTrue(pageJson.get("policyEpoch").isString());
        assertEquals(Long.toString(large), pageJson.get("policyEpoch").asString());
        assertThrows(UnsupportedOperationException.class, () -> page.items().clear());
        assertThrows(UnsupportedOperationException.class, () -> proposal.allowedActions().clear());
    }

    @Test void controllerUsesUseCaseAndKeepsForbiddenDistinctFromStepUp() throws Exception {
        var service = mock(PolicyPublicationUseCase.class);
        var mvc = MockMvcBuilders.standaloneSetup(new PolicyPublicationController(service))
                .setControllerAdvice(new PolicyPublicationExceptionHandler(),new OperationVerificationExceptionHandler()).build();
        when(service.propose(13, "{}")).thenThrow(new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required(new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement(com.tiny.platform.accesscontrol.application.pbac.PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"1",true,java.util.Set.of(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Method.TOTP),300)));
        mvc.perform(post("/platform/policies/proposals").contentType("application/json")
                        .content("{\"expectedEpoch\":13,\"document\":\"{}\"}"))
                .andExpect(status().is(428)).andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED"));
        doThrow(new AccessDeniedException("not an independent approver")).when(service).approve("p1", "digest");
        mvc.perform(post("/platform/policies/proposals/p1/approve").contentType("application/json")
                        .content("{\"reviewedDigest\":\"digest\"}"))
                .andExpect(status().isForbidden());
        verify(service).propose(13, "{}");
        verify(service).approve("p1", "digest");
        verifyNoMoreInteractions(service);
    }
    @Test void approvalUsesTheSameOperationVerificationContract() throws Exception {
        var service=mock(PolicyPublicationUseCase.class);
        var required=new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement(com.tiny.platform.accesscontrol.application.pbac.PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"3",true,java.util.Set.of(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Method.TOTP),300);
        doThrow(new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required(required)).when(service).approve("p1","digest");
        var mvc=MockMvcBuilders.standaloneSetup(new PolicyPublicationController(service)).setControllerAdvice(new PolicyPublicationExceptionHandler(),new OperationVerificationExceptionHandler()).build();
        mvc.perform(post("/platform/policies/proposals/p1/approve").contentType("application/json").content("{\"reviewedDigest\":\"digest\"}"))
                .andExpect(status().is(428)).andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED"))
                .andExpect(jsonPath("$.action").value(required.action())).andExpect(jsonPath("$.revision").value("3"));
        verify(service).approve("p1","digest");verifyNoMoreInteractions(service);
    }
    @Test void publicationConflictIsAnApplicationContract() throws Exception {
        var service = mock(PolicyPublicationUseCase.class);
        when(service.propose(13, "{}")).thenThrow(new PolicyPublicationUseCase.PublicationConflict(new IllegalStateException("changed")));
        var mvc = MockMvcBuilders.standaloneSetup(new PolicyPublicationController(service))
            .setControllerAdvice(new PolicyPublicationExceptionHandler(),new OperationVerificationExceptionHandler()).build();
        mvc.perform(post("/platform/policies/proposals").contentType("application/json")
            .content("{\"expectedEpoch\":13,\"document\":\"{}\"}"))
            .andExpect(status().isConflict());
    }
}
