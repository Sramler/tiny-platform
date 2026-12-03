package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.workflow.model.*;
import com.tiny.platform.infrastructure.workflow.repository.WorkflowBusinessRequestRepository;
import com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService;
import com.tiny.platform.workflow.api.*;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Actual approval/rejection/APPLIED dispatch; the native resolver remains an independent controlled port. */
class WorkflowApprovalDelegationDispatchTest {
    static Stream<Arguments> scenarios(){return new com.tiny.platform.authorization.contracts.WorkflowOperationContracts().modules().stream()
        .filter(module->module.id().equals("workflow-business")).flatMap(module->module.operations().stream()).flatMap(contract->contract.executionPoints().stream())
        .filter(point->point.endsWith(".approve")).flatMap(point->Stream.of("approve","reject","applied").map(state->Arguments.of(point.substring("workflow-business.".length(),point.length()-".approve".length()),state)));}
    @ParameterizedTest @MethodSource("scenarios")
    void currentApprovalAndConditionalNativeClaimsCannotBeSkippedOrPersistedWhenCaptureRejects(String family,String state){
        var registry=new OperationRegistry(Arrays.stream(WorkflowBusinessDomainCommands.Phase.values()).map(phase->new OperationRegistry.Operation(
            "customer:approval:"+phase.name().toLowerCase(Locale.ROOT),"workflow-business-request",Set.of("workflow-business."+family+"."+phase.name().toLowerCase(Locale.ROOT)),new AttributeSchema(Map.of()))).toList());
        var repository=mock(WorkflowBusinessRequestRepository.class);var authority=mock(DelegationAuthority.class);var nativeCommands=mock(WorkflowBusinessDomainCommands.class);
        var service=new WorkflowBusinessRequestService(repository,new ObjectMapper(),registry);service.setDelegationAuthority(authority);ReflectionTestUtils.setField(service,"domainCommands",nativeCommands);
        var entity=new WorkflowBusinessRequestEntity();entity.setId(7L);entity.setScopeType(ProcessModelScopeType.PLATFORM);entity.setProcessKey(family);entity.setProcessDefinitionId("definition");entity.setSubmittedInputHash("a".repeat(64));entity.setPayloadJson("{}");entity.setStatus("applied".equals(state)?WorkflowBusinessRequestStatus.APPLIED:WorkflowBusinessRequestStatus.SUBMITTED);
        when(repository.findByProcessInstanceId("instance")).thenReturn(Optional.of(entity));
        var nativeBinding=new DelegationAuthority.Binding(1L,"PLATFORM",null,"customer:native:write","fixture","target","0","a".repeat(64));
        when(nativeCommands.bindings(any())).thenReturn(List.of(nativeBinding));
        var captured=new ArrayList<DelegationAuthority.Binding>();var rejected=new AccessDeniedException("Selected original authority rejected");
        when(authority.capture(anyList(),any(),eq("camunda-engine"))).thenAnswer(i->{captured.addAll(i.getArgument(0));throw rejected;});
        var auth=new UsernamePasswordAuthenticationToken("fixture","unused",List.of());
        try(var current=mockStatic(CurrentActorResolver.class)){
            current.when(()->CurrentActorResolver.resolveUserId(auth)).thenReturn(1L);
            Map<String,Object> variables="reject".equals(state)?Map.of("decision","REJECT"):Map.of("decision","APPROVE");
            assertSame(rejected,assertThrows(AccessDeniedException.class,()->service.authorizeTask(new WorkflowTaskContext("task","name","taskdef","instance","definition",family,null),variables,auth)));
        }
        assertEquals("customer:approval:approve",captured.getFirst().action());assertEquals(1L,captured.getFirst().subjectId());assertEquals("PLATFORM",captured.getFirst().scopeType());
        if("approve".equals(state)){assertEquals(List.of(captured.getFirst(),nativeBinding),captured);verify(nativeCommands).bindings(argThat(submission->submission.processKey().equals(family)&&submission.actorId()==1));}
        else{assertEquals(1,captured.size());verifyNoInteractions(nativeCommands);}
        assertNull(entity.getApprovalDelegationId());verify(repository,never()).saveAndFlush(any());
    }
}
