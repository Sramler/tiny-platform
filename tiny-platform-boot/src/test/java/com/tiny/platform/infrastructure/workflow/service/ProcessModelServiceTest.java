package com.tiny.platform.infrastructure.workflow.service;

import com.tiny.platform.workflow.core.BpmnValidationHelper;
import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelDeployResponse;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelDto;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelValidationResponse;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelEntity;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelStatus;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelValidationStatus;
import com.tiny.platform.infrastructure.workflow.repository.ProcessModelRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProcessModelServiceTest {

    private static final String BPMN_XML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL">
          <bpmn:process id="leave_process" name="Leave Process" isExecutable="true" />
        </bpmn:definitions>
        """;

    @Mock
    private ProcessModelRepository repository;

    @Mock
    private BpmnValidationHelper bpmnValidationHelper;

    @Mock
    private ProcessModelBusinessValidationService businessValidationService;

    @Mock
    private ProcessEngineService processEngineService;

    private ProcessModelService service;
    private final com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries queries=org.mockito.Mockito.mock(com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries.class);

    @BeforeEach
    void setUp() {
        service = new ProcessModelService(repository, bpmnValidationHelper, businessValidationService, processEngineService, mutationFixture(), queries);
        lenient().when(repository.saveAndFlush(any(ProcessModelEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(businessValidationService.validate(any(), any(), any()))
            .thenReturn(ProcessModelBusinessValidationService.BusinessValidationResult.empty());
    }

    private com.tiny.platform.workflow.api.WorkflowModelMutations mutationFixture() {
        var fixture=org.mockito.Mockito.mock(com.tiny.platform.workflow.api.WorkflowModelMutations.class);
        org.mockito.Mockito.lenient().when(fixture.execute(any(),any(),any())).thenAnswer(invocation->{
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("fixture-actor","unused",List.of()));
            return ((java.util.function.Supplier<?>)invocation.getArgument(2)).get();
        });
        org.mockito.Mockito.lenient().when(fixture.save(any(),any(),any())).thenAnswer(invocation->{
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("fixture-actor","unused",List.of()));
            return ((java.util.function.Supplier<?>)invocation.getArgument(2)).get();
        });
        return fixture;
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void create_whenPlatformScope_savesPlatformModelWithoutTenant() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        when(repository.findMaxVersionInScope(ProcessModelScopeType.PLATFORM, null, "leave_process"))
            .thenReturn(null);

        ProcessModelDto dto = service.create(
            new ProcessModelRequests.Create(null, null, "desc", null, BPMN_XML, "<svg/>")
        );

        assertThat(dto.modelKey()).isEqualTo("leave_process");
        assertThat(dto.name()).isEqualTo("Leave Process");
        assertThat(dto.scopeType()).isEqualTo("PLATFORM");
        assertThat(dto.recordTenantId()).isNull();
        assertThat(dto.status()).isEqualTo("DRAFT");
        assertThat(dto.validationStatus()).isEqualTo("NOT_VALIDATED");
        verify(repository).existsByScopeAndModelKeyAndVersion(ProcessModelScopeType.PLATFORM, null, "leave_process", 1);
    }

    @Test
    void create_whenTenantScope_savesTenantModel() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(7L);
        when(repository.findMaxVersionInScope(ProcessModelScopeType.TENANT, 7L, "leave_process"))
            .thenReturn(2);

        ProcessModelDto dto = service.create(
            new ProcessModelRequests.Create(null, "Custom Name", null, null, BPMN_XML, null)
        );

        assertThat(dto.scopeType()).isEqualTo("TENANT");
        assertThat(dto.recordTenantId()).isEqualTo(7L);
        assertThat(dto.version()).isEqualTo(3);
        verify(repository).existsByScopeAndModelKeyAndVersion(ProcessModelScopeType.TENANT, 7L, "leave_process", 3);
    }

    @Test
    void create_whenTenantScopeWithoutTenant_rejectsRequest() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);

        assertThatThrownBy(() -> service.create(
            new ProcessModelRequests.Create(null, null, null, null, BPMN_XML, null)
        ))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("当前请求未解析到有效租户上下文");
    }

    @Test void listGroupsDelegatesBoundedIntentWithoutLoadingRawEntities() {
        var query=new com.tiny.platform.workflow.api.WorkflowModelQuery("name","key",1,10);
        var page=new com.tiny.platform.application.oauth.workflow.model.ProcessModelPage<com.tiny.platform.application.oauth.workflow.model.ProcessModelGroupSummary>(List.of(),0,1,10);
        when(queries.groups(query)).thenReturn(page);
        assertThat(service.listGroupsCurrentScope(query)).isSameAs(page);
        verifyNoInteractions(repository);
    }

    @Test
    void deploy_whenTenantModel_passesOnlyContentAndServerOrigin() throws Exception {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.TENANT, 9L);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.TENANT, 9L)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        when(processEngineService.deployProcess(new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(BPMN_XML,"Leave Process",com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL)))
            .thenReturn(new com.tiny.platform.workflow.api.WorkflowDeploymentReceipt("dep-1","leave_process:1:dep-1",1,"leave_process"));

        ProcessModelDeployResponse response = service.deploy(10L);

        assertThat(response.deploymentId()).isEqualTo("dep-1");
        assertThat(response.processDefinitionId()).isEqualTo("leave_process:1:dep-1");
        assertThat(response.processDefinitionVersion()).isEqualTo(1);
        assertThat(response.processDefinitionKey()).isEqualTo("leave_process");
        assertThat(entity.getProcessDefinitionId()).isEqualTo("leave_process:1:dep-1");
        assertThat(entity.getProcessDefinitionVersion()).isEqualTo(1);
        assertThat(response.status()).isEqualTo("DEPLOYED");
        assertThat(entity.getStatus()).isEqualTo(ProcessModelStatus.DEPLOYED);
        assertThat(entity.getValidationStatus()).isEqualTo(ProcessModelValidationStatus.PASSED);
        verify(processEngineService).deployProcess(new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(BPMN_XML,"Leave Process",com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL));
    }

    @Test
    void deploy_whenPlatformModel_passesOnlyContentAndServerOrigin() throws Exception {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.PLATFORM, null);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.PLATFORM, null)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        when(processEngineService.deployProcess(new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(BPMN_XML,"Leave Process",com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL)))
            .thenReturn(new com.tiny.platform.workflow.api.WorkflowDeploymentReceipt("dep-platform","leave_process:2:dep-platform",2,"leave_process"));

        ProcessModelDeployResponse response = service.deploy(10L);

        assertThat(response.deploymentId()).isEqualTo("dep-platform");
        assertThat(response.processDefinitionId()).isEqualTo("leave_process:2:dep-platform");
        assertThat(response.processDefinitionVersion()).isEqualTo(2);
        assertThat(entity.getProcessDefinitionId()).isEqualTo("leave_process:2:dep-platform");
        verify(processEngineService).deployProcess(new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(BPMN_XML,"Leave Process",com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL));
    }

    @Test
    void deploy_preservesPolicyDenialWithoutSavingModel() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        var entity=draftEntity(ProcessModelScopeType.TENANT,9L);
        when(repository.findByIdInScope(10L,ProcessModelScopeType.TENANT,9L)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        var denial=new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(
            new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
                com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY,"NO_COMPLETE_AUTHORIZATION",
                java.util.Set.of(),java.util.Set.of(),java.util.Set.of()));
        when(processEngineService.deployProcess(any())).thenThrow(denial);
        assertThatThrownBy(()->service.deploy(10L)).isSameAs(denial);
        verify(repository,never()).saveAndFlush(any());
        assertThat(entity.getStatus()).isEqualTo(ProcessModelStatus.DRAFT);
    }

    @Test
    void deploy_whenValidationFails_doesNotDeploy() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.TENANT, 9L);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.TENANT, 9L)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(false));

        assertThatThrownBy(() -> service.deploy(10L))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("BPMN XML 验证失败");

        assertThat(entity.getValidationStatus()).isEqualTo(ProcessModelValidationStatus.FAILED);
    }

    @Test
    void deploy_whenSkeletonGateFails_neverReachesEngineDeployment() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.PLATFORM, null);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.PLATFORM, null)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        // The governed rail gates on the shared skeleton invariants BEFORE any engine call.
        // (DemoUsageApprovalModelInvariants / WorkflowModelInvariantResolver.validate, L78.)
        when(businessValidationService.validate(any(), any(), any()))
            .thenReturn(new ProcessModelBusinessValidationService.BusinessValidationResult(
                List.of("骨架不变量校验失败: 缺少 documentDecision 网关"), List.of()));

        assertThatThrownBy(() -> service.deploy(10L))
            .isInstanceOf(BusinessException.class);

        verifyNoInteractions(processEngineService);
        assertThat(entity.getValidationStatus()).isEqualTo(ProcessModelValidationStatus.FAILED);
    }

    @Test
    void validate_doesNotDemoteDeployedModelToDraftOrValidated() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        var entity=draftEntity(ProcessModelScopeType.PLATFORM,null);entity.setStatus(ProcessModelStatus.DEPLOYED);
        entity.setDeploymentId("deployed");
        when(repository.findByIdInScope(10L,ProcessModelScopeType.PLATFORM,null)).thenReturn(Optional.of(entity));
        assertThatThrownBy(()->service.validate(10L)).isInstanceOf(BusinessException.class);
        assertThat(entity.getStatus()).isEqualTo(ProcessModelStatus.DEPLOYED);
        verify(repository,never()).saveAndFlush(any());
        verifyNoInteractions(bpmnValidationHelper);
    }

    @Test void archivedModelsCannotBeValidatedBackIntoDrafts() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        var entity=draftEntity(ProcessModelScopeType.PLATFORM,null);entity.setStatus(ProcessModelStatus.ARCHIVED);
        when(repository.findByIdInScope(10L,ProcessModelScopeType.PLATFORM,null)).thenReturn(Optional.of(entity));
        assertThatThrownBy(()->service.validate(10L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(bpmnValidationHelper);verify(repository,never()).saveAndFlush(any());
    }
    @Test void draftRequiresMatchingSingleProcessAndBoundsBeforeRepositoryAccess() {
        assertThatThrownBy(()->service.create(new ProcessModelRequests.Create("other",null,null,null,BPMN_XML,null))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.create(new ProcessModelRequests.Create(null,null,null,null,"x".repeat(4*1024*1024+1),null))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.update(1L,new ProcessModelRequests.Update(null,null,BPMN_XML,null,null))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void validate_whenBusinessReferenceFails_marksModelFailed() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.PLATFORM, null);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.PLATFORM, null)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        when(businessValidationService.validate(BPMN_XML, ProcessModelScopeType.PLATFORM, null))
            .thenReturn(new ProcessModelBusinessValidationService.BusinessValidationResult(
                List.of("权限码不存在、未启用或不属于当前 scope: workflow:platform:demo:start"),
                List.of("表单注册中心尚未接入当前校验链，本次仅校验 formKey 非空与格式")
            ));

        ProcessModelValidationResponse response = service.validate(10L);

        assertThat(response.valid()).isFalse();
        assertThat(response.message()).contains("流程模型业务校验失败");
        assertThat(response.warnings()).contains("表单注册中心尚未接入当前校验链，本次仅校验 formKey 非空与格式");
        assertThat(entity.getStatus()).isEqualTo(ProcessModelStatus.DRAFT);
        assertThat(entity.getValidationStatus()).isEqualTo(ProcessModelValidationStatus.FAILED);
        assertThat(entity.getValidationSummary()).contains("Errors:");
    }

    @Test
    void deploy_whenBusinessReferenceFails_doesNotDeploy() throws Exception {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.PLATFORM, null);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.PLATFORM, null)).thenReturn(Optional.of(entity));
        when(bpmnValidationHelper.validateBpmnXml(BPMN_XML)).thenReturn(validationResult(true));
        when(businessValidationService.validate(BPMN_XML, ProcessModelScopeType.PLATFORM, null))
            .thenReturn(new ProcessModelBusinessValidationService.BusinessValidationResult(
                List.of("角色不存在、未启用或不属于当前 scope: ROLE_PLATFORM_PRODUCT"),
                List.of()
            ));

        assertThatThrownBy(() -> service.deploy(10L))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("流程模型业务校验失败");

        assertThat(entity.getValidationStatus()).isEqualTo(ProcessModelValidationStatus.FAILED);
        verify(processEngineService, never()).deployProcess(any());
    }

    @Test
    void delete_whenDraftNotDeployed_deletesModel() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.TENANT, 9L);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.TENANT, 9L)).thenReturn(Optional.of(entity));

        service.delete(10L);

        verify(repository).delete(entity);
    }

    @Test
    void delete_whenValidatedNotDeployed_deletesModel() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.PLATFORM, null);
        entity.setStatus(ProcessModelStatus.VALIDATED);
        entity.setValidationStatus(ProcessModelValidationStatus.PASSED);
        when(repository.findByIdInScope(10L, ProcessModelScopeType.PLATFORM, null)).thenReturn(Optional.of(entity));

        service.delete(10L);

        verify(repository).delete(entity);
    }

    @Test
    void delete_whenModelWasDeployed_rejectsAndKeepsRecord() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.TENANT, 9L);
        entity.setStatus(ProcessModelStatus.DEPLOYED);
        entity.setDeploymentId("dep-1");
        when(repository.findByIdInScope(10L, ProcessModelScopeType.TENANT, 9L)).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> service.delete(10L))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("仅允许删除未部署的草稿或已校验草稿");

        verify(repository, never()).delete(any());
    }

    @Test
    void delete_whenModelHasRuntimeReference_rejectsEvenIfStatusIsDraft() {
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);
        TenantContext.setActiveTenantId(9L);
        ProcessModelEntity entity = draftEntity(ProcessModelScopeType.TENANT, 9L);
        entity.setProcessDefinitionId("def-1");
        when(repository.findByIdInScope(10L, ProcessModelScopeType.TENANT, 9L)).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> service.delete(10L))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("仅允许删除未部署的草稿或已校验草稿");

        verify(repository, never()).delete(any());
        verifyNoInteractions(processEngineService);
    }

    private static ProcessModelEntity draftEntity(ProcessModelScopeType scopeType, Long tenantId) {
        ProcessModelEntity entity = new ProcessModelEntity();
        entity.setId(10L);
        entity.setModelKey("leave_process");
        entity.setName("Leave Process");
        entity.setScopeType(scopeType);
        entity.setTenantId(tenantId);
        entity.setVersion(1);
        entity.setBpmnXml(BPMN_XML);
        entity.setStatus(ProcessModelStatus.DRAFT);
        entity.setValidationStatus(ProcessModelValidationStatus.NOT_VALIDATED);
        entity.setLockVersion(0L);
        return entity;
    }

    private static BpmnValidationHelper.BpmnValidationResult validationResult(boolean valid) {
        BpmnValidationHelper.BpmnValidationResult result = new BpmnValidationHelper.BpmnValidationResult();
        result.setValid(valid);
        result.setMessage(valid ? "BPMN XML 验证通过" : "BPMN XML 验证失败");
        if (!valid) {
            result.addWarning("invalid gateway");
        }
        return result;
    }
}
