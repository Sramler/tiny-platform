package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ObjectAuthorizationHttpResultTest {
    private final PbacExecutionService execution=mock(PbacExecutionService.class);
    private final Probe probe=new Probe(new TinyObjectAuthorizationManager(execution));
    @BeforeEach void principal(){SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("actor","",List.of()));}
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();}
    @Test void standardVerifyRetainsPolicyReasonAndNeverEntersBusinessOnDeny()throws Exception{
        var decision=new PolicyModel.Decision(PolicyModel.Outcome.DENY,"NO_COMPLETE_AUTHORIZATION",Set.of(),Set.of(),Set.of());
        doThrow(new PbacExecutionService.AuthorizationRejected(decision)).when(execution).execute(any(),any());
        mvc().perform(get("/object-probe")).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NO_COMPLETE_AUTHORIZATION"));
        assertEquals(0,probe.calls);
    }
    @Test void standardVerifyDoesNotConvertConfiguredVerificationIntoForbidden()throws Exception{
        doThrow(new OperationVerification.Required(new OperationVerification.Requirement("test:object:update","2",true,Set.of(OperationVerification.Method.PASSWORD),60)))
            .when(execution).execute(any(),any());
        mvc().perform(get("/object-probe")).andExpect(status().is(428)).andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED"));
        assertEquals(0,probe.calls);
    }
    private org.springframework.test.web.servlet.MockMvc mvc(){return MockMvcBuilders.standaloneSetup(probe).setControllerAdvice(new PbacAuthorizationExceptionHandler(),new OperationVerificationExceptionHandler()).build();}
    @RestController static final class Probe {
        private final TinyObjectAuthorizationManager manager;int calls;
        Probe(TinyObjectAuthorizationManager manager){this.manager=manager;}
        @GetMapping("/object-probe") Map<String,String> read(){
            manager.verify(()->SecurityContextHolder.getContext().getAuthentication(),new PbacExecutionService.Invocation("object.update","7"));
            calls++;return Map.of("status","ok");
        }
    }
}
