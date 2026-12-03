package com.tiny.platform.infrastructure.workflow.service;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;


import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.workflow.api.WorkflowTaskContext;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestEntity;
import com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestStatus;
import com.tiny.platform.infrastructure.workflow.repository.WorkflowBusinessRequestRepository;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class WorkflowBusinessRequestService {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;


    private static final Set<String> PLATFORM_WORKFLOW_KEYS = Set.of(
        "platform_tenant_onboarding",
        "platform_tenant_plan_change",
        "platform_tenant_suspend_restore",
        "platform_permission_publish",
        "platform_role_baseline_change",
        "platform_connector_publish",
        "platform_template_publish",
        "platform_config_change"
    );

    private static final Set<String> SENSITIVE_FIELDS = Set.of(
        "initialAdminPassword",
        "initialAdminConfirmPassword",
        "password",
        "secret",
        "clientSecret"
    );

    private final WorkflowBusinessRequestRepository repository;
    private final ObjectMapper objectMapper;
    private com.tiny.platform.identityaccess.application.port.DelegationAuthority delegationAuthority;
    private com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands domainCommands;
    private java.util.List<com.tiny.platform.workflow.api.WorkflowBusinessInputPreparer> preparers=java.util.List.of();
    private com.tiny.platform.workflow.api.WorkflowPublicationRuntime publishedAssets;
    @Autowired public void setPublishedAssets(com.tiny.platform.workflow.api.WorkflowPublicationRuntime assets) { publishedAssets=java.util.Objects.requireNonNull(assets); }
    @Autowired public void setInputPreparers(org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowBusinessInputPreparer> contributions) {
        preparers=contributions.orderedStream().toList();
        var owners=new java.util.HashSet<String>();
        for(var preparer:preparers)for(var key:preparer.processKeys())if(!owners.add(key))throw new IllegalStateException("Duplicate workflow input preparer: "+key);
    }
    public Map<String,Object> prepareInput(String processKey,String exactDefinitionId,Map<String,Object> input) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !java.util.Objects.equals(org.springframework.transaction.support.TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Workflow input preparation requires the owned writable repeatable-read start transaction");
        var source=input==null?new java.util.LinkedHashMap<String,Object>():new java.util.LinkedHashMap<>(input);
        if(source.keySet().stream().anyMatch(k->k==null||k.startsWith("tp")))throw new IllegalArgumentException("Browser input cannot set server workflow metadata");
        var matching=preparers.stream().filter(p->p.processKeys().contains(processKey)).toList();
        if(matching.size()==1)source=new java.util.LinkedHashMap<>(matching.getFirst().prepare(processKey,exactDefinitionId,source));
        else if("platform_tenant_onboarding".equals(processKey))throw new org.springframework.security.access.AccessDeniedException("Native credential input preparation required");
        if(containsSensitiveInput(source))
            throw new org.springframework.security.access.AccessDeniedException("Unprepared credentials must not enter workflow persistence");
        return source;
    }
    private static boolean containsSensitiveInput(Object value) {
        if (value instanceof Map<?,?> fields) {
            for (var field : fields.entrySet())
                if (SENSITIVE_FIELDS.contains(String.valueOf(field.getKey())) || containsSensitiveInput(field.getValue())) return true;
        } else if (value instanceof Iterable<?> elements) {
            for (Object element : elements) if (containsSensitiveInput(element)) return true;
        } else if (value instanceof Object[] elements) {
            for (Object element : elements) if (containsSensitiveInput(element)) return true;
        }
        return false;
    }
    @Autowired public void setDomainCommands(org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands> commands) {
        this.domainCommands=commands.getIfAvailable();
    }
    @Autowired public void setDelegationAuthority(com.tiny.platform.identityaccess.application.port.DelegationAuthority authority) {
        this.delegationAuthority=java.util.Objects.requireNonNull(authority);
    }


    public WorkflowBusinessRequestService(WorkflowBusinessRequestRepository repository,ObjectMapper objectMapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {this.registry=java.util.Objects.requireNonNull(registry);
        this.repository=java.util.Objects.requireNonNull(repository);
        this.objectMapper=java.util.Objects.requireNonNull(objectMapper);
    }

    @Transactional
    public Optional<Long> createSubmittedRequest(
        String processKey,
        String activeTenantId,
        String processDefinitionId,
        Map<String, Object> variables,
        Authentication authentication
    ) {
        if (!isPlatformWorkflow(processKey)) {
            return Optional.empty();
        }
        if(variables!=null && containsSensitiveInput(variables))
            throw new org.springframework.security.access.AccessDeniedException("Unprepared credentials must not enter workflow business input");

        ProcessModelScopeType scopeType = scopeType(activeTenantId);
        if(scopeType!=ProcessModelScopeType.PLATFORM)throw new org.springframework.security.access.AccessDeniedException("Platform business-family scope required");
        Long tenantId = tenantId(activeTenantId);
        String requestId = requiredText(variables, "requestId");
        String requestTitle = requiredText(variables, "requestTitle");
        String requestReason = requiredText(variables, "requestReason");

        repository.findByScopeAndRequestId(scopeType, tenantId, requestId)
            .ifPresent(existing -> {
                if (!WorkflowBusinessRequestStatus.START_FAILED.equals(existing.getStatus())
                    && !WorkflowBusinessRequestStatus.REJECTED.equals(existing.getStatus())
                    && !WorkflowBusinessRequestStatus.FAILED.equals(existing.getStatus())) {
                    throw BusinessException.conflict("业务申请单已存在: " + requestId);
                }
            });

        WorkflowBusinessRequestEntity entity = new WorkflowBusinessRequestEntity();
        entity.setScopeType(scopeType);
        entity.setTenantId(tenantId);
        entity.setRequestId(requestId);
        entity.setRequestTitle(requestTitle);
        entity.setRequestReason(requestReason);
        entity.setProcessKey(processKey);
        entity.setProcessDefinitionId(processDefinitionId);
        Long stableActor=com.tiny.platform.core.oauth.security.CurrentActorResolver.resolveUserId(authentication);
        if(stableActor==null || stableActor<=0 || delegationAuthority==null) throw new org.springframework.security.access.AccessDeniedException("Current stable subject and persisted workflow delegation required");
        var submitted=com.tiny.platform.workflow.api.WorkflowBusinessInput.submitted(variables);
        entity.setSubmittedSubjectId(stableActor);
        if(publishedAssets==null)throw new org.springframework.security.access.AccessDeniedException("Published workflow configuration reader required");
        if(writeJson(submitted).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>publishedAssets.submittedInputLimit())
            throw new IllegalArgumentException("Workflow submitted input exceeds published limit");
        entity.setSubmittedInputHash(inputHash(submitted));
        entity.setSubmittedInputKeys(writeJson(submitted.keySet()));
        entity.setStatus(WorkflowBusinessRequestStatus.SUBMITTED);
        entity.setCreatedBy(actor(authentication));
        entity.setUpdatedBy(actor(authentication));
        entity.setPayloadJson(writeJson(maskSensitiveValues(variables)));
        entity=repository.saveAndFlush(entity);
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,processKey).orElseThrow();
        var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(stableActor,scopeType.name(),tenantId,
            family.start(registry),("workflow-business-request"),entity.getId().toString(),"0",entity.getSubmittedInputHash());
        var delegation=delegationAuthority.capture(java.util.List.of(binding),submissionCommand(entity),"camunda-engine");
        entity.setSubmissionDelegationId(delegation.id().toString());
        entity=repository.saveAndFlush(entity);
        return Optional.of(entity.getId());
    }

    public record PreparedStart(String confirmationId,String processDefinitionId,String inputHash,String scopeType,String recordTenantId,Map<String,Object> preview) {}
    public record ConfirmedStart(long requestId,Map<String,Object> variables) {}
    @Transactional
    public PreparedStart prepareSubmittedRequest(String processKey,String activeTenantId,String exactDefinitionId,Map<String,Object> variables,Authentication authentication) {
        long id=createSubmittedRequest(processKey,activeTenantId,exactDefinitionId,variables,authentication)
            .orElseThrow(()->new IllegalArgumentException("Only registered business families support preparation"));
        var entity=repository.findById(id).orElseThrow(()->new IllegalStateException("Prepared workflow request missing"));
        entity.setStatus(WorkflowBusinessRequestStatus.PREPARED);entity=repository.saveAndFlush(entity);
        var preview=new LinkedHashMap<>(com.tiny.platform.workflow.api.WorkflowBusinessInput.submitted(variables));
        if(preview.remove("initialAdminCredentialHandle")!=null)preview.put("initialAdministratorCredential","已由服务端受限准备");
        return new PreparedStart(entity.getSubmissionDelegationId(),exactDefinitionId,entity.getSubmittedInputHash(),entity.getScopeType().name(),activeTenantId,java.util.Collections.unmodifiableMap(preview));
    }
    @Transactional
    public ConfirmedStart consumePrepared(String processKey,String activeTenantId,String exactDefinitionId,Map<String,Object> confirmation,Authentication authentication) {
        if(confirmation==null || !confirmation.keySet().equals(Set.of("confirmationId")) || !(confirmation.get("confirmationId") instanceof String id)
            || !id.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw new org.springframework.security.access.AccessDeniedException("Server preparation confirmation required");
        var entity=repository.findPreparedForUpdate(id).orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Prepared workflow request absent"));
        Long actor=com.tiny.platform.core.oauth.security.CurrentActorResolver.resolveUserId(authentication);
        if(actor==null || !actor.equals(entity.getSubmittedSubjectId()) || entity.getStatus()!=WorkflowBusinessRequestStatus.PREPARED
            || entity.getProcessInstanceId()!=null || !processKey.equals(entity.getProcessKey()) || !exactDefinitionId.equals(entity.getProcessDefinitionId())
            || entity.getScopeType()!=scopeType(activeTenantId) || !java.util.Objects.equals(entity.getTenantId(),tenantId(activeTenantId)))
            throw new org.springframework.security.access.AccessDeniedException("Prepared identity, scope, definition or state changed");
        var variables=objectMapper.readValue(entity.getPayloadJson(),LinkedHashMap.class);
        var keys=objectMapper.readValue(entity.getSubmittedInputKeys(),java.util.List.class);
        if(keys==null || keys.isEmpty() || keys.size()>256 || keys.stream().anyMatch(key->!(key instanceof String)))
            throw new org.springframework.security.access.AccessDeniedException("Prepared immutable input keys required");
        @SuppressWarnings("unchecked") var original=com.tiny.platform.workflow.api.WorkflowBusinessInput.original(variables,(java.util.List<String>)keys);
        if(!inputHash(original).equals(entity.getSubmittedInputHash()) || containsSensitiveInput(original))
            throw new org.springframework.security.access.AccessDeniedException("Prepared immutable input changed");
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,processKey).orElseThrow();
        var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(actor,entity.getScopeType().name(),entity.getTenantId(),family.start(registry),
            ("workflow-business-request"),entity.getId().toString(),"0",entity.getSubmittedInputHash());
        // Reuse the original command/proof. capture's retry validates current authentication, strong state and the same original sources.
        var originalDelegation=delegationAuthority.capture(java.util.List.of(binding),submissionCommand(entity),"camunda-engine");
        if(!id.equals(originalDelegation.id().toString()))throw new org.springframework.security.access.AccessDeniedException("Prepared original authority changed");
        entity.setStatus(WorkflowBusinessRequestStatus.SUBMITTED);entity=repository.saveAndFlush(entity);
        variables.put("tpBusinessRequestId",entity.getId());
        return new ConfirmedStart(entity.getId(),variables);
    }
    private static java.util.UUID submissionCommand(WorkflowBusinessRequestEntity entity) {
        String identity="workflow-business-start:"+entity.getScopeType()+":"+entity.getTenantId()+":"+entity.getId();
        return java.util.UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Transactional
    public void attachProcessInstance(Long requestPk, String processInstanceId, String processDefinitionId, Authentication authentication) {
        if (requestPk == null || requestPk <= 0) {
            return;
        }
        WorkflowBusinessRequestEntity entity = repository.findById(requestPk).orElse(null);
        if (entity == null) {
            return;
        }
        entity.setProcessInstanceId(processInstanceId);
        if(processDefinitionId!=null && !java.util.Objects.equals(processDefinitionId,entity.getProcessDefinitionId()))
            throw new org.springframework.security.access.AccessDeniedException("Submitted exact definition cannot change");
        entity.setUpdatedBy(actor(authentication));
        repository.save(entity);
    }

    @Transactional
    public void rejectTask(WorkflowTaskContext taskContext, Map<String, Object> variables, Authentication authentication) {
        WorkflowBusinessRequestEntity entity = findByProcessInstanceId(taskContext.processInstanceId()).orElse(null);
        if (entity == null) {
            return;
        }
        String decision = normalizeDecision(firstText(variables, "decision", "approvalResult"));
        entity.setLastTaskId(taskContext.taskId());
        entity.setLastTaskKey(taskContext.taskDefinitionKey());
        entity.setLastDecision(decision);
        entity.setLastActionBy(actor(authentication));
        entity.setStatus(WorkflowBusinessRequestStatus.REJECTED);
        entity.setCompletedAt(LocalDateTime.now());
        entity.setDomainStatus("REJECTED");
        entity.setUpdatedBy(actor(authentication));
        entity.setResultJson(mergeResultJson(entity.getResultJson(), Map.of(
            "decision", decision,
            "domainStatus", "REJECTED",
            "workflowStatus", "REJECTED",
            "taskId", taskContext.taskId(),
            "taskKey", taskContext.taskDefinitionKey(),
            "taskName", taskContext.taskName(),
            "payload", maskSensitiveValues(variables)
        )));
        repository.saveAndFlush(entity);
    }

    @Transactional
    public void finishTask(
        WorkflowTaskContext taskContext,
        Map<String, Object> variables,
        Authentication authentication,
        boolean processHasOpenTasks
    ) {
        WorkflowBusinessRequestEntity entity = findByProcessInstanceId(taskContext.processInstanceId()).orElse(null);
        if (entity == null) {
            return;
        }
        String decision = normalizeDecision(firstText(variables, "decision", "approvalResult"));
        entity.setLastTaskId(taskContext.taskId());
        entity.setLastTaskKey(taskContext.taskDefinitionKey());
        entity.setLastDecision(decision);
        entity.setLastActionBy(actor(authentication));
        entity.setUpdatedBy(actor(authentication));
        entity.setResultJson(mergeResultJson(entity.getResultJson(), Map.of(
            "decision",
            decision,
            "taskId",
            taskContext.taskId(),
            "taskKey",
            taskContext.taskDefinitionKey(),
            "taskName",
            taskContext.taskName(),
            "workflowStatus",
            processHasOpenTasks ? "APPROVED_IN_STEP" : "COMPLETED",
            "payload",
            maskSensitiveValues(variables)
        )));

        if ("REJECT".equals(decision)) {
            entity.setStatus(WorkflowBusinessRequestStatus.REJECTED);
            entity.setCompletedAt(LocalDateTime.now());
            entity.setDomainStatus("REJECTED");
            repository.save(entity);
            return;
        }

        if (WorkflowBusinessRequestStatus.APPLIED.equals(entity.getStatus())) {
            if (!processHasOpenTasks) {
                entity.setStatus(WorkflowBusinessRequestStatus.COMPLETED);
                entity.setCompletedAt(LocalDateTime.now());
                if (entity.getDomainStatus() == null) {
                    entity.setDomainStatus("COMPLETED");
                }
            }
        } else if (processHasOpenTasks) {
            entity.setStatus(WorkflowBusinessRequestStatus.APPROVED_IN_STEP);
        } else {
            entity.setStatus(WorkflowBusinessRequestStatus.APPROVED_IN_STEP);
            entity.setDomainStatus("PENDING_DOMAIN_EXECUTION");
        }
        repository.save(entity);
    }

    @Transactional
    public void applyConnector(DelegateExecution execution, String connectorKey) {
        if(publishedAssets==null)throw new org.springframework.security.access.AccessDeniedException("Native published connector reader required");
        publishedAssets.assertConnectorEnabled(connectorKey);
        if(execution==null || execution.getProcessBusinessKey()==null || !execution.getProcessBusinessKey().matches("pbac-request:[1-9][0-9]{0,18}"))
            throw new org.springframework.security.access.AccessDeniedException("Trusted engine business request binding required");
        String processInstanceId=execution.getProcessInstanceId();
        var entity=repository.findById(Long.parseLong(execution.getProcessBusinessKey().substring("pbac-request:".length())))
            .orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Persisted workflow business request required"));
        if(!java.util.Objects.equals(entity.getProcessDefinitionId(),execution.getProcessDefinitionId())
            || !java.util.Objects.equals(entity.getTenantId()==null?null:entity.getTenantId().toString(),execution.getTenantId())
            || entity.getProcessInstanceId()!=null && !entity.getProcessInstanceId().equals(processInstanceId))
            throw new org.springframework.security.access.AccessDeniedException("Exact persisted workflow instance binding required");
        if(entity.getProcessInstanceId()==null)entity.setProcessInstanceId(processInstanceId);
        String expectedConnector=switch(entity.getProcessKey()) {
            case "platform_tenant_onboarding"->"platformTenantProvisioningConnector";
            case "platform_tenant_plan_change"->"platformTenantPlanChangeConnector";
            case "platform_tenant_suspend_restore"->"platformTenantLifecycleConnector";
            case "platform_permission_publish"->"platformPermissionPublishConnector";
            case "platform_role_baseline_change"->"platformRoleBaselineConnector";
            case "platform_connector_publish"->"platformConnectorPublishConnector";
            case "platform_template_publish"->"platformTemplatePublishConnector";
            case "platform_config_change"->"platformConfigChangeConnector";
            default->throw new org.springframework.security.access.AccessDeniedException("Registered workflow family required");
        };
        if(!expectedConnector.equals(connectorKey))throw new org.springframework.security.access.AccessDeniedException("Connector does not belong to persisted workflow family");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("connectorKey", connectorKey);
        result.put("processKey", entity.getProcessKey());
        result.put("requestId", entity.getRequestId());

        execution.setVariable("tpBusinessRequestId", entity.getId());
        execution.setVariable("tpBusinessRequestStatus", entity.getStatus().name());
        execution.setVariable("tpBusinessRequestTitle", entity.getRequestTitle());

        entity.setStatus(WorkflowBusinessRequestStatus.APPLYING);
        entity.setUpdatedBy(connectorKey);

        if(domainCommands==null || delegationAuthority==null || entity.getApprovalDelegationId()==null || entity.getApprovalBindings()==null)
            throw new org.springframework.security.access.AccessDeniedException("Native domain command and persistent approval delegation required");
        var input=originalInput(entity,execution.getVariables());
        var bindings=readBindings(entity.getApprovalBindings());
        var delegateId=java.util.UUID.fromString(entity.getApprovalDelegationId());
        delegationAuthority.revalidate(delegateId,bindings,"camunda-engine",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
        result.putAll(domainCommands.execute(new com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Command(
            entity.getId(),entity.getProcessKey(),entity.getProcessDefinitionId(),processInstanceId,"0",entity.getSubmittedInputHash(),input,delegateId,bindings)));
        entity.setDomainResourceType(String.valueOf(result.get("resourceType")));
        entity.setDomainResourceId(String.valueOf(result.get("resourceId")));
        Object nativeStatus=result.containsKey("domainStatus")?result.get("domainStatus"):result.get("status");
        if(!(nativeStatus instanceof String status)||status.isBlank()||"RECORDED".equals(status))
            throw new org.springframework.security.access.AccessDeniedException("Committed native business result required");
        entity.setDomainStatus(status);

        entity.setStatus(WorkflowBusinessRequestStatus.APPLIED);
        entity.setAppliedAt(LocalDateTime.now());
        entity.setResultJson(writeJson(result));
        repository.save(entity);

        execution.setVariable("tpBusinessRequestStatus", entity.getStatus().name());
        execution.setVariable("tpBusinessResourceType", entity.getDomainResourceType());
        execution.setVariable("tpBusinessResourceId", entity.getDomainResourceId());
        execution.setVariable("tpBusinessResourceStatus", entity.getDomainStatus());
        execution.setVariable("tpBusinessConnectorKey", connectorKey);
    }

    @Transactional
    public void authorizeTask(WorkflowTaskContext context,Map<String,Object> submittedVariables,Authentication authentication) {
        if(!isPlatformWorkflow(context.processDefinitionKey()))return;
        var entity=findByProcessInstanceId(context.processInstanceId()).orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Persisted workflow request required"));
        Long actor=com.tiny.platform.core.oauth.security.CurrentActorResolver.resolveUserId(authentication);
        if(actor==null || actor<=0 || delegationAuthority==null || !java.util.Objects.equals(entity.getProcessDefinitionId(),context.processDefinitionId()))
            throw new org.springframework.security.access.AccessDeniedException("Current actor and exact workflow definition required");
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,entity.getProcessKey()).orElseThrow();
        var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(actor,entity.getScopeType().name(),entity.getTenantId(),
            family.approve(registry),("workflow-business-request"),entity.getId().toString(),"0",entity.getSubmittedInputHash());
        var bindings=new java.util.ArrayList<com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding>();bindings.add(binding);
        boolean alreadyApplied=WorkflowBusinessRequestStatus.APPLIED.equals(entity.getStatus());
        if(alreadyApplied && isRejectDecision(submittedVariables))throw new org.springframework.security.access.AccessDeniedException("Applied business result cannot be rejected as an unapplied request");
        if(!alreadyApplied && !isRejectDecision(submittedVariables)) {
            if(domainCommands==null)throw new org.springframework.security.access.AccessDeniedException("Native workflow domain adapter required");
            Map<String,Object> input=objectMapper.readValue(entity.getPayloadJson(),LinkedHashMap.class);
            bindings.addAll(domainCommands.bindings(new com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Submission(
                actor,entity.getScopeType().name(),entity.getTenantId(),entity.getId(),entity.getProcessKey(),entity.getProcessDefinitionId(),entity.getSubmittedInputHash(),input)));
        }
        var delegate=delegationAuthority.capture(bindings,java.util.UUID.randomUUID(),"camunda-engine");
        if(!alreadyApplied){entity.setApprovalDelegationId(delegate.id().toString());entity.setApprovalBindings(writeJson(bindings));repository.saveAndFlush(entity);}
    }
    private java.util.List<com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding> readBindings(String json) {
        var values=objectMapper.readValue(json,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding[].class);
        return com.tiny.platform.identityaccess.application.port.DelegationAuthority.checkedBindings(java.util.Arrays.asList(values));
    }
    private Map<String,Object> originalInput(WorkflowBusinessRequestEntity entity,Map<String,Object> variables) {
        var keys=objectMapper.readValue(entity.getSubmittedInputKeys(),String[].class);
        var input=com.tiny.platform.workflow.api.WorkflowBusinessInput.original(variables,java.util.Arrays.asList(keys));
        if(!entity.getSubmittedInputHash().equals(inputHash(input)))throw new org.springframework.security.access.AccessDeniedException("Submitted workflow input changed");
        return input;
    }

    public boolean isPlatformWorkflow(String processKey) {
        return processKey != null && PLATFORM_WORKFLOW_KEYS.contains(processKey);
    }

    public boolean isRejectDecision(Map<String, Object> variables) {
        return "REJECT".equals(normalizeDecision(firstText(variables, "decision", "approvalResult")));
    }

    private Optional<WorkflowBusinessRequestEntity> findByProcessInstanceId(String processInstanceId) {
        if (processInstanceId == null || processInstanceId.isBlank()) {
            return Optional.empty();
        }
        return repository.findByProcessInstanceId(processInstanceId);
    }

    private ProcessModelScopeType scopeType(String activeTenantId) {
        return activeTenantId == null || activeTenantId.isBlank()
            ? ProcessModelScopeType.PLATFORM
            : ProcessModelScopeType.TENANT;
    }

    private Long tenantId(String activeTenantId) {
        if (activeTenantId == null || activeTenantId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(activeTenantId.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "租户上下文不合法: " + activeTenantId, ex);
        }
    }

    private static String actor(Authentication authentication) {
        return java.util.Objects.requireNonNullElse(CurrentActorResolver.resolveActorName(authentication), "system");
    }

    private static String requiredText(Map<String, Object> variables, String field) {
        String value = optionalText(variables, field);
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "缺少必填业务字段: " + field);
        }
        return value;
    }

    private static String optionalText(Map<String, Object> variables, String field) {
        if (variables == null) {
            return null;
        }
        Object value = variables.get(field);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String firstText(Map<String, Object> variables, String firstField, String secondField) {
        String first = optionalText(variables, firstField);
        return first != null ? first : optionalText(variables, secondField);
    }

    private static String stringValue(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? fallback : text;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeDecision(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "APPROVED" -> "APPROVE";
            case "REJECTED" -> "REJECT";
            case "APPROVE", "REJECT" -> normalized;
            default -> null;
        };
    }

    private String inputHash(Map<String,Object> input) {
        try {
            byte[] bytes=objectMapper.writeValueAsBytes(input);
            if(bytes.length>262144)throw new IllegalArgumentException("Workflow business input budget exceeded");
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, "序列化流程业务申请数据失败: " + ex.getMessage(), ex);
        }
    }

    private String mergeResultJson(String existingJson, Map<String, Object> updates) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (existingJson != null && !existingJson.isBlank()) {
            try {
                Map<String, Object> existing = objectMapper.readValue(existingJson, LinkedHashMap.class);
                if (existing != null) {
                    merged.putAll(existing);
                }
            } catch (Exception ignored) {
                merged.put("existingResultJson", existingJson);
            }
        }
        if (updates != null) {
            merged.putAll(updates);
        }
        return writeJson(merged);
    }

    private Map<String, Object> maskSensitiveValues(Map<String, Object> source) {
        Map<String, Object> masked = new LinkedHashMap<>();
        if (source == null) {
            return masked;
        }
        source.forEach((key, value) -> {
            if (SENSITIVE_FIELDS.contains(key)) {
                masked.put(key, "***");
            } else {
                masked.put(key, value);
            }
        });
        return masked;
    }
}
