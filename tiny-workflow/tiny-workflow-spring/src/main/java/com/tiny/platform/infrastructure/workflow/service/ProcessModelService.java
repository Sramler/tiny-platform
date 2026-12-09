package com.tiny.platform.infrastructure.workflow.service;

import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelDeployResponse;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelDto;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelRequests;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelValidationResponse;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelEntity;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelStatus;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelValidationStatus;
import com.tiny.platform.infrastructure.workflow.repository.ProcessModelRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@Transactional(readOnly = true)
@ConditionalOnProperty(prefix = "camunda.bpm", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ProcessModelService {

    private final ProcessModelRepository repository;
    private final BpmnValidationHelper bpmnValidationHelper;
    private final ProcessModelBusinessValidationService businessValidationService;
    private final ProcessEngineService processEngineService;
    private final com.tiny.platform.workflow.api.WorkflowModelMutations modelMutations;
    private final com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries modelQueries;

    public ProcessModelService(
        ProcessModelRepository repository,
        BpmnValidationHelper bpmnValidationHelper,
        ProcessModelBusinessValidationService businessValidationService,
        ProcessEngineService processEngineService,
        com.tiny.platform.workflow.api.WorkflowModelMutations modelMutations,
        com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries modelQueries
    ) {
        this.repository = repository;
        this.bpmnValidationHelper = bpmnValidationHelper;
        this.businessValidationService = businessValidationService;
        this.processEngineService = processEngineService;
        this.modelMutations = java.util.Objects.requireNonNull(modelMutations);
        this.modelQueries = java.util.Objects.requireNonNull(modelQueries);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public com.tiny.platform.application.oauth.workflow.model.ProcessModelPage<com.tiny.platform.application.oauth.workflow.model.ProcessModelSummary> listCurrentScope(
            com.tiny.platform.workflow.api.WorkflowModelQuery query) {
        return modelQueries.list(query);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public com.tiny.platform.application.oauth.workflow.model.ProcessModelPage<com.tiny.platform.application.oauth.workflow.model.ProcessModelGroupSummary> listGroupsCurrentScope(
            com.tiny.platform.workflow.api.WorkflowModelQuery query) {
        return modelQueries.groups(query);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public ProcessModelDto getCurrentScope(Long id) {
        return modelQueries.content(id);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public ProcessModelDto create(ProcessModelRequests.Create request) {
        if(request==null) throw new BusinessException(ErrorCode.INVALID_PARAMETER,"请求体不能为空");
        var draft=draft(request.modelKey(),request.name(),request.description(),request.bpmnXml(),request.svg(),request.version(),null);
        return modelMutations.save(null,draft,()->{
            ScopeContext scope=currentScope();
            int version=draft.version()!=null?draft.version():nextVersion(scope,draft.modelKey());
            if(repository.existsByScopeAndModelKeyAndVersion(scope.scopeType(),scope.tenantId(),draft.modelKey(),version))
                throw BusinessException.alreadyExists("同一作用域下流程模型版本已存在");
            ProcessModelEntity entity=new ProcessModelEntity();
            entity.setModelKey(draft.modelKey());entity.setVersion(version);
            entity.setScopeType(scope.scopeType());entity.setTenantId(scope.tenantId());
            entity.setCreatedBy(currentActor());
            applyDraft(entity,draft);
            return ProcessModelDto.from(saveModel(entity));
        });
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public ProcessModelDto update(Long id, ProcessModelRequests.Update request) {
        if(id==null || id<=0 || request==null || request.lockVersion()==null) throw new BusinessException(ErrorCode.INVALID_PARAMETER,"请求体和 lockVersion 必填");
        var draft=draft(null,request.name(),request.description(),request.bpmnXml(),request.svg(),null,request.lockVersion());
        return modelMutations.save(id,draft,()->{
            ProcessModelEntity entity=requireScopedModel(id);
            if(!canDeleteDraft(entity) || !entity.getModelKey().equals(draft.modelKey()))
                throw new BusinessException(ErrorCode.RESOURCE_STATE_INVALID,"仅允许编辑相同 modelKey 的未部署草稿");
            if(!draft.lockVersion().equals(entity.getLockVersion()))
                throw new BusinessException(ErrorCode.RESOURCE_CONFLICT,"模型已被其他人更新，请刷新后重试");
            applyDraft(entity,draft);
            return ProcessModelDto.from(saveModel(entity));
        });
    }

    private static com.tiny.platform.workflow.api.WorkflowModelDraft draft(String key,String name,String description,String xml,String svg,Integer version,Long lock) {
        // Bound input before parsing; the resulting immutable bytes are both authorized and persisted.
        if(xml==null || xml.length()>4*1024*1024 || xml.getBytes(StandardCharsets.UTF_8).length>4*1024*1024)
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,"BPMN 内容超出预算或为空");
        String content=requireText(xml,"bpmnXml 不能为空");
        BpmnMetadata metadata=extractMetadata(content);
        if(metadata.processId()==null || key!=null && !key.isBlank() && !key.strip().equals(metadata.processId()))
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,"modelKey 必须等于唯一 BPMN process id");
        try {
            return new com.tiny.platform.workflow.api.WorkflowModelDraft(metadata.processId(),firstText(name,metadata.processName(),metadata.processId()),
                description,content,svg,version,lock);
        } catch(IllegalArgumentException invalid) { throw new BusinessException(ErrorCode.INVALID_PARAMETER,invalid.getMessage(),invalid); }
    }

    private static String currentActor() {
        return CurrentActorResolver.resolveActorName(
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }

    private static void applyDraft(ProcessModelEntity entity,com.tiny.platform.workflow.api.WorkflowModelDraft draft) {
        entity.setName(draft.name());entity.setDescription(draft.description());entity.setBpmnXml(draft.bpmnXml());entity.setSvg(draft.svg());
        entity.setUpdatedBy(currentActor());entity.setStatus(ProcessModelStatus.DRAFT);
        entity.setValidationStatus(ProcessModelValidationStatus.NOT_VALIDATED);entity.setValidationSummary(null);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public ProcessModelValidationResponse validate(Long id) {
        return modelMutations.execute(("workflow-model.validate"),id,
            () -> validateAuthorized(id));
    }

    private ProcessModelValidationResponse validateAuthorized(Long id) {
        String actor = currentActor();
        ProcessModelEntity entity = requireScopedModel(id);
        if (!canDeleteDraft(entity)) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_INVALID,"已部署模型不可重新改写校验状态，请创建新草稿");
        }
        ValidationOutcome outcome = validateModelXml(entity);
        entity.setValidationStatus(outcome.valid()
            ? ProcessModelValidationStatus.PASSED
            : ProcessModelValidationStatus.FAILED);
        entity.setValidationSummary(toValidationSummary(outcome));
        entity.setStatus(outcome.valid() ? ProcessModelStatus.VALIDATED : ProcessModelStatus.DRAFT);
        entity.setUpdatedBy(actor);
        saveModel(entity);

        return new ProcessModelValidationResponse(
            entity.getId(),
            outcome.valid(),
            outcome.message(),
            List.copyOf(outcome.warnings()),
            entity.getValidationStatus().name()
        );
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public ProcessModelDeployResponse deploy(Long id) {
        return modelMutations.execute(("workflow-model.deploy"),id,
            ()->deployAuthorized(id));
    }

    private ProcessModelDeployResponse deployAuthorized(Long id) {
        String actor=currentActor();
        ProcessModelEntity entity = requireScopedModel(id);
        if(!canDeleteDraft(entity)) throw new BusinessException(ErrorCode.RESOURCE_STATE_INVALID,"仅允许部署未部署草稿，请创建新版本");
        ValidationOutcome validation = validateModelXml(entity);
        if (!validation.valid()) {
            entity.setValidationStatus(ProcessModelValidationStatus.FAILED);
            entity.setValidationSummary(toValidationSummary(validation));
            entity.setUpdatedBy(actor);
            saveModel(entity);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, validation.message());
        }

        try {
            var receipt = processEngineService.deployProcess(new com.tiny.platform.workflow.api.WorkflowDeploymentCommand(
                entity.getBpmnXml(),entity.getName(),com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.SAVED_MODEL));
            entity.setDeploymentId(receipt.deploymentId());
            entity.setProcessDefinitionId(receipt.processDefinitionId());
            entity.setProcessDefinitionVersion(receipt.processDefinitionVersion());
            entity.setProcessDefinitionKey(receipt.processDefinitionKey() != null
                ? receipt.processDefinitionKey() : entity.getModelKey());
            entity.setStatus(ProcessModelStatus.DEPLOYED);
            entity.setValidationStatus(ProcessModelValidationStatus.PASSED);
            entity.setValidationSummary(toValidationSummary(validation));
            entity.setDeployedBy(actor);
            entity.setDeployedAt(LocalDateTime.now());
            entity.setUpdatedBy(actor);
            saveModel(entity);
            return new ProcessModelDeployResponse(
                entity.getId(),
                receipt.deploymentId(),
                entity.getProcessDefinitionKey(),
                entity.getProcessDefinitionId(),
                entity.getProcessDefinitionVersion(),
                entity.getStatus().name(),
                "流程模型部署成功"
            );
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected
                | org.springframework.security.access.AccessDeniedException | BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, "流程模型部署失败: " + ex.getMessage(), ex);
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public void delete(Long id) {
        modelMutations.execute(("workflow-model.delete"),id,()->{
            deleteAuthorized(id);return Boolean.TRUE;
        });
    }

    private void deleteAuthorized(Long id) {
        ProcessModelEntity entity = requireScopedModel(id);
        if (!canDeleteDraft(entity)) {
            throw new BusinessException(
                ErrorCode.RESOURCE_STATE_INVALID,
                "仅允许删除未部署的草稿或已校验草稿"
            );
        }
        repository.delete(entity);
    }

    private ProcessModelEntity requireScopedModel(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "模型 ID 必须为正整数");
        }
        ScopeContext scope = currentScope();
        return repository.findByIdInScope(id, scope.scopeType(), scope.tenantId())
            .orElseThrow(() -> BusinessException.notFound("流程模型不存在或不属于当前作用域"));
    }

    private ProcessModelEntity saveModel(ProcessModelEntity entity) {
        try {
            return repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, "同一作用域下流程模型版本已存在", ex);
        }
    }

    private static boolean canDeleteDraft(ProcessModelEntity entity) {
        return (ProcessModelStatus.DRAFT.equals(entity.getStatus())
            || ProcessModelStatus.VALIDATED.equals(entity.getStatus()))
            && isBlank(entity.getDeploymentId())
            && isBlank(entity.getProcessDefinitionId());
    }

    private int nextVersion(ScopeContext scope, String modelKey) {
        Integer maxVersion = repository.findMaxVersionInScope(scope.scopeType(), scope.tenantId(), modelKey);
        return maxVersion == null ? 1 : maxVersion + 1;
    }

    private ScopeContext currentScope() {
        if (TenantContext.isPlatformScope()) {
            return new ScopeContext(ProcessModelScopeType.PLATFORM, null);
        }
        Long activeTenantId = TenantContext.getActiveTenantId();
        if (activeTenantId == null || activeTenantId <= 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "当前请求未解析到有效租户上下文");
        }
        return new ScopeContext(ProcessModelScopeType.TENANT, activeTenantId);
    }

    private ValidationOutcome validateModelXml(ProcessModelEntity entity) {
        ScopeContext scope = new ScopeContext(entity.getScopeType(), entity.getTenantId());
        BpmnValidationHelper.BpmnValidationResult bpmnResult = bpmnValidationHelper.validateBpmnXml(entity.getBpmnXml());
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>(bpmnResult.getWarnings());
        if (bpmnResult.isValid()) {
            ProcessModelBusinessValidationService.BusinessValidationResult businessResult =
                businessValidationService.validate(entity.getBpmnXml(), scope.scopeType(), scope.tenantId());
            errors.addAll(businessResult.errors());
            warnings.addAll(businessResult.warnings());
        }
        boolean valid = bpmnResult.isValid() && errors.isEmpty();
        String message = validationMessage(bpmnResult, errors, warnings, valid);
        return new ValidationOutcome(valid, message, List.copyOf(errors), List.copyOf(warnings));
    }

    private static String validationMessage(
        BpmnValidationHelper.BpmnValidationResult bpmnResult,
        List<String> errors,
        List<String> warnings,
        boolean valid
    ) {
        if (!bpmnResult.isValid()) {
            return bpmnResult.getMessage();
        }
        if (!errors.isEmpty()) {
            return "流程模型业务校验失败: " + String.join("；", errors);
        }
        if (!warnings.isEmpty()) {
            return "流程模型校验通过，存在 " + warnings.size() + " 条警告";
        }
        return bpmnResult.getMessage() != null ? bpmnResult.getMessage() : "流程模型校验通过";
    }

    private static String toValidationSummary(ValidationOutcome result) {
        StringBuilder summary = new StringBuilder(result.message() != null ? result.message() : "");
        if (!result.errors().isEmpty()) {
            summary.append("\nErrors:\n");
            result.errors().forEach(error -> summary.append("- ").append(error).append('\n'));
        }
        if (!result.warnings().isEmpty()) {
            summary.append("\nWarnings:\n");
            result.warnings().forEach(warning -> summary.append("- ").append(warning).append('\n'));
        }
        return summary.toString().trim();
    }

    private static String requireText(String value, String message) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, message);
        }
        return normalized;
    }

    private static String firstText(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            String normalized = blankToNull(value);
            if (normalized != null) {
                return normalized;
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static BpmnMetadata extractMetadata(String bpmnXml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            disableXmlExternalEntities(factory);
            InputSource source = new InputSource(new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)));
            Element root = factory.newDocumentBuilder().parse(source).getDocumentElement();
            NodeList processNodes = root.getElementsByTagNameNS("*", "process");
            if (processNodes.getLength() == 0) {
                processNodes = root.getElementsByTagName("process");
            }
            if (processNodes.getLength() != 1 || !(processNodes.item(0) instanceof Element process)) {
                return new BpmnMetadata(null, null);
            }
            return new BpmnMetadata(blankToNull(process.getAttribute("id")), blankToNull(process.getAttribute("name")));
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "BPMN XML 解析失败: " + ex.getMessage(), ex);
        }
    }

    private static void disableXmlExternalEntities(DocumentBuilderFactory factory) {
        trySetFeature(factory, "http://apache.org/xml/features/disallow-doctype-decl");
        trySetFeature(factory, "http://xml.org/sax/features/external-general-entities");
        trySetFeature(factory, "http://xml.org/sax/features/external-parameter-entities");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
    }

    private static void trySetFeature(DocumentBuilderFactory factory, String feature) {
        try {
            boolean enabled = !"http://xml.org/sax/features/external-general-entities".equals(feature)
                && !"http://xml.org/sax/features/external-parameter-entities".equals(feature);
            factory.setFeature(feature, enabled);
        } catch (Exception ignored) {
        }
    }

    private record ScopeContext(ProcessModelScopeType scopeType, Long tenantId) {
    }

    private record ValidationOutcome(boolean valid, String message, List<String> errors, List<String> warnings) {
    }

    private record BpmnMetadata(String processId, String processName) {
    }
}
