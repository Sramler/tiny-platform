package com.tiny.platform.infrastructure.workflow.service;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.workflow.model.*;
import com.tiny.platform.infrastructure.workflow.repository.WorkflowBusinessRequestRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import com.tiny.platform.workflow.api.*;
import java.time.Instant;
import java.util.*;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Request protocol only; real domain/source/PDP execution is verified independently. */
class WorkflowBusinessRequestServiceTest {
    WorkflowBusinessRequestRepository repository; DelegationAuthority authority;WorkflowBusinessDomainCommands commands;
    WorkflowBusinessRequestService service;DelegateExecution execution;final ObjectMapper json=new ObjectMapper();
    UUID delegation=UUID.randomUUID();
    @BeforeEach void setup(){
        repository=mock(WorkflowBusinessRequestRepository.class);authority=mock(DelegationAuthority.class);commands=mock(WorkflowBusinessDomainCommands.class);execution=mock(DelegateExecution.class);
        service=new WorkflowBusinessRequestService(repository,json,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var assets=mock(com.tiny.platform.workflow.api.WorkflowPublicationRuntime.class);when(assets.submittedInputLimit()).thenReturn(262144);service.setPublishedAssets(assets);
        service.setDelegationAuthority(authority);ObjectProvider<WorkflowBusinessDomainCommands> provider=mock(ObjectProvider.class);when(provider.getIfAvailable()).thenReturn(commands);service.setDomainCommands(provider);
        when(repository.saveAndFlush(any())).thenAnswer(call->{WorkflowBusinessRequestEntity row=call.getArgument(0);if(row.getId()==null)row.setId(101L);return row;});
        when(repository.save(any())).thenAnswer(call->call.getArgument(0));
        when(authority.capture(anyList(),any(),eq("camunda-engine"))).thenAnswer(call->new DelegationAuthority.Delegation(delegation,call.getArgument(0),new DelegationAuthority.Evidence("proof","strong",Instant.EPOCH,Instant.now().plusSeconds(60),Instant.now().plusSeconds(30))));
    }
    @Test void inputPreparationCannotPersistCredentialOutsideOwnedStartTransaction(){
        assertThatThrownBy(()->service.prepareInput("platform_tenant_onboarding","definition-1",Map.of("initialAdminPassword","not-persistable")))
            .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(repository,authority,commands);
    }
    @Test void nestedSecretCannotEnterBusinessRequestPersistence(){
        assertThatThrownBy(()->service.createSubmittedRequest("platform_tenant_onboarding",null,"definition-1",
            Map.of("requestId","REQ","nested",List.of(Map.of("clientSecret","not-persistable"))),actor()))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(repository,authority,commands);
    }
    private static JwtAuthenticationToken actor(){return new JwtAuthenticationToken(Jwt.withTokenValue("test").header("alg","RS256").subject("opaque-oidc-subject").claim("username","platform-admin").claim("userId",1L).build());}
    private static String hash(byte[] value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value));}catch(Exception failure){throw new IllegalStateException(failure);}}
    @Test void preparedCredentialHandleIsHashedAndExactSubjectDefinitionArePersisted(){
        var input=Map.<String,Object>of("requestId","REQ-001","requestTitle","Onboard","requestReason","approved business","initialAdminCredentialHandle",UUID.randomUUID().toString());
        when(repository.findByScopeAndRequestId(ProcessModelScopeType.PLATFORM,null,"REQ-001")).thenReturn(Optional.empty());
        assertThat(service.createSubmittedRequest("platform_tenant_onboarding",null,"definition-1",input,actor())).contains(101L);
        var captor=org.mockito.ArgumentCaptor.forClass(WorkflowBusinessRequestEntity.class);verify(repository,times(2)).saveAndFlush(captor.capture());var row=captor.getValue();
        assertThat(row.getPayloadJson()).contains("initialAdminCredentialHandle").doesNotContain("initialAdminPassword");assertThat(row.getSubmittedInputHash()).isEqualTo(hash(json.writeValueAsBytes(WorkflowBusinessInput.submitted(input))));
        assertThat(row.getSubmittedSubjectId()).isEqualTo(1L);assertThat(row.getProcessDefinitionId()).isEqualTo("definition-1");assertThat(row.getSubmissionDelegationId()).isEqualTo(delegation.toString());
        assertThat(row.getCreatedBy()).isEqualTo("platform-admin");
        assertThat(row.getUpdatedBy()).isEqualTo("platform-admin");
    }
    private WorkflowBusinessRequestEntity bound(Map<String,Object> input){
        var row=new WorkflowBusinessRequestEntity();row.setId(10L);row.setScopeType(ProcessModelScopeType.PLATFORM);row.setRequestId("REQ-001");row.setRequestTitle("Request");row.setProcessKey("platform_tenant_plan_change");row.setProcessDefinitionId("definition-1");row.setProcessInstanceId("instance-1");row.setSubmittedSubjectId(1L);row.setSubmittedInputHash(hash(json.writeValueAsBytes(WorkflowBusinessInput.submitted(input))));row.setSubmittedInputKeys(json.writeValueAsString(input.keySet()));row.setPayloadJson(json.writeValueAsString(input));row.setApprovalDelegationId(delegation.toString());
        var binding=new DelegationAuthority.Binding(1,"PLATFORM",null,"workflow:platform:tenant-plan-change:approve","workflow-business-request","10","0",row.getSubmittedInputHash());row.setApprovalBindings(json.writeValueAsString(List.of(binding)));
        when(repository.findById(10L)).thenReturn(Optional.of(row));when(repository.findByProcessInstanceId("instance-1")).thenReturn(Optional.of(row));when(execution.getProcessBusinessKey()).thenReturn("pbac-request:10");when(execution.getProcessInstanceId()).thenReturn("instance-1");when(execution.getProcessDefinitionId()).thenReturn("definition-1");when(execution.getTenantId()).thenReturn(null);when(execution.getVariables()).thenReturn(input);return row;
    }
    @Test void browserOrProcessVariableRequestIdCannotBindConnector(){
        when(execution.getVariable("tpBusinessRequestId")).thenReturn(10L);
        assertThatThrownBy(()->service.applyConnector(execution,"platformTenantPlanChangeConnector")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(authority,commands);
    }
    @Test void changedSubmittedTargetCannotReachDelegationOrDomainWrite(){
        bound(Map.of("requestId","REQ-001","tenantId","2","expectedRevision","0","targetPlanCode","PRO"));when(execution.getVariables()).thenReturn(Map.of("requestId","REQ-001","tenantId","3","expectedRevision","0","targetPlanCode","PRO"));
        assertThatThrownBy(()->service.applyConnector(execution,"platformTenantPlanChangeConnector")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class).hasMessageContaining("input changed");verifyNoInteractions(authority,commands);
    }
    @Test void connectorForAnotherBusinessFamilyCannotExecute(){
        bound(Map.of("requestId","REQ-001"));assertThatThrownBy(()->service.applyConnector(execution,"platformPermissionPublishConnector")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);verifyNoInteractions(authority,commands);
    }
    @Test void currentDelegateIsCheckedBeforeNativeDomainCommandAndResultIsPersisted(){
        var row=bound(Map.of("requestId","REQ-001","tenantId","2","expectedRevision","0","targetPlanCode","PRO"));when(commands.execute(any())).thenReturn(Map.of("resourceType","TENANT","resourceId","2","domainStatus","TENANT_PLAN_CHANGED"));
        service.applyConnector(execution,"platformTenantPlanChangeConnector");var order=inOrder(authority,commands,repository);order.verify(authority).revalidate(eq(delegation),anyList(),eq("camunda-engine"),eq(DelegationAuthority.Stage.START));order.verify(commands).execute(any());order.verify(repository).save(row);
        assertThat(row.getStatus()).isEqualTo(WorkflowBusinessRequestStatus.APPLIED);assertThat(row.getDomainStatus()).isEqualTo("TENANT_PLAN_CHANGED");
    }
    @Test void engineEndWithoutNativeBusinessCommitIsNotReportedAsCompleted(){
        var row=bound(Map.of("requestId","REQ-001"));service.finishTask(new WorkflowTaskContext("task","task","review","instance-1","definition-1","platform_tenant_plan_change",null),Map.of("decision","APPROVE","comment","review"),actor(),false);
        assertThat(row.getStatus()).isEqualTo(WorkflowBusinessRequestStatus.APPROVED_IN_STEP);assertThat(row.getDomainStatus()).isEqualTo("PENDING_DOMAIN_EXECUTION");assertThat(row.getCompletedAt()).isNull();
    }    @Test void serverPreparationReturnsMaskedReceiptAndCommitConsumesOnlySameImmutableEvidence(){
        var last=new java.util.concurrent.atomic.AtomicReference<WorkflowBusinessRequestEntity>();
        doAnswer(call->{WorkflowBusinessRequestEntity row=call.getArgument(0);if(row.getId()==null)row.setId(101L);last.set(row);return row;}).when(repository).saveAndFlush(any());
        when(repository.findById(101L)).thenAnswer(call->Optional.ofNullable(last.get()));
        when(repository.findPreparedForUpdate(delegation.toString())).thenAnswer(call->Optional.ofNullable(last.get()));
        var fields=Map.<String,Object>of("requestId","PREPARED-1","requestTitle","Prepared business","requestReason","Explicit intent","initialAdminCredentialHandle",UUID.randomUUID().toString());
        var receipt=service.prepareSubmittedRequest("platform_tenant_onboarding",null,"definition-1",fields,actor());
        assertThat(receipt.preview()).doesNotContainKey("initialAdminCredentialHandle").containsKey("initialAdministratorCredential");
        assertThat(last.get().getStatus()).isEqualTo(WorkflowBusinessRequestStatus.PREPARED);
        var confirmed=service.consumePrepared("platform_tenant_onboarding",null,"definition-1",Map.of("confirmationId",receipt.confirmationId()),actor());
        assertThat(confirmed.requestId()).isEqualTo(101);assertThat(confirmed.variables()).containsEntry("tpBusinessRequestId",101L).containsKey("initialAdminCredentialHandle");
        assertThat(last.get().getStatus()).isEqualTo(WorkflowBusinessRequestStatus.SUBMITTED);
        var ids=org.mockito.ArgumentCaptor.forClass(UUID.class);verify(authority,times(2)).capture(anyList(),ids.capture(),eq("camunda-engine"));assertThat(ids.getAllValues().getFirst()).isEqualTo(ids.getAllValues().getLast());
        assertThatThrownBy(()->service.consumePrepared("platform_tenant_onboarding",null,"definition-1",Map.of("confirmationId",receipt.confirmationId()),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void preparedCommitRejectsChangedIdentityDefinitionOrPersistedPayloadBeforeAuthority(){
        var row=bound(Map.of("requestId","REQ-001","tenantId","2"));row.setProcessInstanceId(null);row.setStatus(WorkflowBusinessRequestStatus.PREPARED);row.setSubmissionDelegationId(delegation.toString());
        when(repository.findPreparedForUpdate(delegation.toString())).thenReturn(Optional.of(row));
        assertThatThrownBy(()->service.consumePrepared(row.getProcessKey(),null,"different-definition",Map.of("confirmationId",delegation.toString()),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        row.setSubmittedSubjectId(2L);assertThatThrownBy(()->service.consumePrepared(row.getProcessKey(),null,"definition-1",Map.of("confirmationId",delegation.toString()),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        row.setSubmittedSubjectId(1L);row.setPayloadJson(json.writeValueAsString(Map.of("requestId","REQ-001","tenantId","3")));
        assertThatThrownBy(()->service.consumePrepared(row.getProcessKey(),null,"definition-1",Map.of("confirmationId",delegation.toString()),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);verifyNoInteractions(authority,commands);
    }
    @Test void rawBusinessCommitCannotBypassServerPreparationOrSupplyExtraFields(){
        assertThatThrownBy(()->service.consumePrepared("platform_config_change",null,"definition-1",Map.of("requestId","RAW"),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(()->service.consumePrepared("platform_config_change",null,"definition-1",Map.of("confirmationId",delegation.toString(),"tenantId","different"),actor())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);verifyNoInteractions(repository,authority,commands);
    }

    @Test void creationUsesReturnedManagedEntityWhenJpaMergesTransientInput(){
        var transientInput=new java.util.concurrent.atomic.AtomicReference<WorkflowBusinessRequestEntity>();
        doAnswer(call->{WorkflowBusinessRequestEntity row=call.getArgument(0);if(row.getId()!=null)return row;
            transientInput.set(row);var managed=new WorkflowBusinessRequestEntity();org.springframework.beans.BeanUtils.copyProperties(row,managed);managed.setId(101L);return managed;
        }).when(repository).saveAndFlush(any());
        var id=service.createSubmittedRequest("platform_config_change",null,"definition-1",Map.of("requestId","MERGED-1","requestTitle","Managed copy","requestReason","Actual repository return"),actor());
        assertThat(id).contains(101L);assertThat(transientInput.get().getId()).isNull();
        var bindings=org.mockito.ArgumentCaptor.forClass(java.util.List.class);verify(authority).capture(bindings.capture(),any(),eq("camunda-engine"));
        assertThat(((DelegationAuthority.Binding)bindings.getValue().getFirst()).resourceId()).isEqualTo("101");
    }

}
