package com.tiny.platform.application.oauth.workflow;

import com.tiny.platform.workflow.api.*;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Forward-only confirmation protocol, authority failures and infrastructure faults stay distinct. */
class WorkflowCancellationProtocolTest {
    ProcessController controller;ProcessEngineService service;
    final UUID id=UUID.fromString("3bc2f39c-35d0-44f9-8033-e7f4b2f5e931");
    @BeforeEach void fixture(){controller=new ProcessController();service=mock(ProcessEngineService.class);ReflectionTestUtils.setField(controller,"processEngineService",service);}
    Map<String,Object> body(){var value=new HashMap<String,Object>();value.put("commandId",id.toString());value.put("expectedDefinitionId","native:1:definition");value.put("expectedEngineRevision","1");value.put("expectedRequestRevision","3");value.put("expectedAuthorityStamp","a".repeat(64));value.put("reason","Explicit confirmed cancellation");return value;}
    @Test void exactConfirmationDelegatesTypedImmutableCommandAndOriginalReceipt(){
        var receipt=new WorkflowCancellationReceipt(id,"instance","native:1:definition","91","4","7","PLATFORM",null,"USER_CANCEL","CANCELLED",Instant.parse("2026-10-08T00:00:00Z"));
        when(service.cancelInstance(eq("instance"),any())).thenReturn(receipt);
        assertThat(controller.cancelInstance("instance",body()).getBody()).isEqualTo(receipt);
        verify(service).cancelInstance("instance",new WorkflowCancellationCommand(id,"native:1:definition","1","3","a".repeat(64),"Explicit confirmed cancellation"));
    }
    @Test void bodylessAndActorOrScopeInjectionAreRejectedBeforeBusinessEntry(){
        assertThatThrownBy(()->controller.cancelInstance("instance",null)).isInstanceOf(IllegalArgumentException.class);
        for(String field:List.of("actorId","scopeType","tenantId","variables")){
            var command=body();command.put(field,"forged");assertThatThrownBy(()->controller.cancelInstance("instance",command)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(service);
    }
    @Test void NumericRevisionOrNonCanonicalUuidCannotBeCoercedIntoConfirmation(){
        var numeric=body();numeric.put("expectedEngineRevision",1L);assertThatThrownBy(()->controller.cancelInstance("instance",numeric)).isInstanceOf(IllegalArgumentException.class);
        var malformed=body();malformed.put("commandId","1-1-1-1-1");assertThatThrownBy(()->controller.cancelInstance("instance",malformed)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(service);
    }
    @Test void OriginalCredentialRejectionIsDeniedAndDatabaseFaultIsNotDisguisedAsPermission(){
        when(service.cancelInstance(eq("instance"),any())).thenThrow(new VerifiedCredentialContext.Rejected("revoked original proof"));
        assertThatThrownBy(()->controller.cancelInstance("instance",body())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var failure=new org.springframework.dao.DataAccessResourceFailureException("actual audit database unavailable");
        when(service.cancelInstance(eq("instance"),any())).thenThrow(failure);
        assertThatThrownBy(()->controller.cancelInstance("instance",body())).isSameAs(failure);
    }
}
