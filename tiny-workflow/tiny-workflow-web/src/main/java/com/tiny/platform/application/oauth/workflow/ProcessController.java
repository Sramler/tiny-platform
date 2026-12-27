package com.tiny.platform.application.oauth.workflow;

import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService;
import com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService;
import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.workflow.api.WorkflowTaskContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

/**
 * SaaS 流程平台统一 API 控制器骨架
 * 按功能模块分类
 */
@RestController
@RequestMapping("/process")
//@CrossOrigin(origins = "*") // 允许跨域访问
@ConditionalOnProperty(prefix = "camunda.bpm", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ProcessController {
    @Autowired
    private com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    @Autowired
    private ProcessEngineService processEngineService;

    @Autowired
    private com.tiny.platform.workflow.api.WorkflowContentOperations contentOperations;

    @Autowired
    private PlatformWorkflowBusinessDataValidationService platformWorkflowBusinessDataValidationService;

    @Autowired
    private WorkflowBusinessRequestService workflowBusinessRequestService;

    // ------------------- 1. 部署记录管理 -------------------
    // 部署写入唯一入口是设计态 POST /process/models/{id}/deploy（治理轨）。
    // 直传端点 /process/deploy 与 /process/deploy-with-info 已按设计文档 §12.1.1 下线，
    // 禁止在此控制器恢复任何「直接部署 XML」的映射。

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String,String>> invalidWorkflowCommand(){
        return ResponseEntity.badRequest().cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("error","INVALID_WORKFLOW_COMMAND"));
    }

    /**
     * 查询部署列表（分页 + 按租户过滤）
     */
    @GetMapping("/deployments")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowDeploymentPage> listDeployments(
            @RequestParam(required = false) String name, @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(processEngineService.listDeployments(
            new com.tiny.platform.workflow.api.WorkflowDeploymentQuery(name,source,page,size)));
    }

    /** Deletes only an independently authorized deployment without instances or business history. */
    @DeleteMapping("/deployment/{deploymentId}")
    public ResponseEntity<Map<String,Object>> deleteDeployment(@PathVariable String deploymentId) {
        processEngineService.deleteDeployment(deploymentId);
        return ResponseEntity.ok(Map.of("success",true,"message","部署删除成功"));
    }

    // ------------------- 2. 流程实例 -------------------

    /**
     * 启动流程实例
     */
    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> start(@RequestParam(value = "processKey") String processKey,
            @RequestParam(value = "expectedDefinitionId") String expectedDefinitionId,
            @RequestBody(required = false) Map<String, Object> variables, Authentication authentication,
            @RequestParam(value = "phase",defaultValue = "COMMIT") String phase) {
        boolean business=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,processKey).isPresent();
        if("PREPARE".equals(phase)) {
            if(!business)throw new IllegalArgumentException("Only registered business families support preparation");
            return processEngineService.prepareProcessStart(processKey,context->{
                requireConfirmedDefinition(expectedDefinitionId,context.processDefinitionId());
                var prepared=workflowBusinessRequestService.prepareInput(context.processKey(),context.processDefinitionId(),variables);
                var validated=platformWorkflowBusinessDataValidationService.prepareStartVariables(context.processKey(),prepared,authentication);
                var receipt=workflowBusinessRequestService.prepareSubmittedRequest(context.processKey(),context.recordTenantId(),context.processDefinitionId(),validated,authentication);
                return ResponseEntity.ok(Map.of("success",true,"prepared",receipt));
            });
        }
        if(!"COMMIT".equals(phase))throw new IllegalArgumentException("Explicit workflow phase PREPARE or COMMIT required");
        return processEngineService.executeProcessStart(processKey, command -> {
            var context = command.context();requireConfirmedDefinition(expectedDefinitionId,context.processDefinitionId());
            Map<String,Object> startVariables;Long businessRequestId;
            if(business) {
                var confirmed=workflowBusinessRequestService.consumePrepared(context.processKey(),context.recordTenantId(),context.processDefinitionId(),variables,authentication);
                businessRequestId=confirmed.requestId();startVariables=new java.util.HashMap<>(confirmed.variables());
            } else {
                var prepared=workflowBusinessRequestService.prepareInput(context.processKey(),context.processDefinitionId(),variables);
                startVariables=new java.util.HashMap<>(platformWorkflowBusinessDataValidationService.prepareStartVariables(context.processKey(),prepared,authentication));
                businessRequestId=null;
            }
            startVariables.remove("tpBusinessRequestId");
            if(businessRequestId!=null)startVariables.put("tpBusinessRequestId",businessRequestId);
            String instanceId = command.start(startVariables);
            workflowBusinessRequestService.attachProcessInstance(businessRequestId,instanceId,null,authentication);
            return ResponseEntity.ok(Map.of("success",true,"instanceId",instanceId,"message","流程实例启动成功"));
        });
    }
    private static void requireConfirmedDefinition(String confirmed,String actual) {
        if(confirmed==null||confirmed.isBlank()||!confirmed.equals(actual))
            throw new org.springframework.security.access.AccessDeniedException("Confirmed exact process definition changed");
    }

    /**
     * 查询流程实例列表
     */
    @GetMapping("/instances")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowInstancePage> listInstances(
            @RequestParam(required = false) String instanceId,
            @RequestParam(required = false) String processKey,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(processEngineService.listProcessInstances(
            new com.tiny.platform.workflow.api.WorkflowInstanceQuery(instanceId, processKey, state, page, size)));
    }

    /**
     * 挂起 / 激活 流程实例
     */
    @PostMapping("/instance/{instanceId}/suspend")
    public ResponseEntity<Map<String, Object>> suspendInstance(@PathVariable String instanceId) {
        try {
            processEngineService.suspendInstance(instanceId);
            return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "流程实例已挂起"
            ));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected e) {
            throw new org.springframework.security.access.AccessDeniedException("Instance state change denied", e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "error", e.getMessage() != null ? e.getMessage() : "未知错误"
            ));
        }
    }

    @PostMapping("/instance/{instanceId}/activate")
    public ResponseEntity<Map<String, Object>> activateInstance(@PathVariable String instanceId) {
        try {
            processEngineService.activateInstance(instanceId);
            return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "流程实例已激活"
            ));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected e) {
            throw new org.springframework.security.access.AccessDeniedException("Instance state change denied", e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "error", e.getMessage() != null ? e.getMessage() : "未知错误"
            ));
        }
    }

    @GetMapping("/instance/{instanceId}/cancellation-preview")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowCancellationPreview> cancellationPreview(@PathVariable String instanceId) {
        return cancellationResult(()->processEngineService.cancellationPreview(instanceId));
    }
    @DeleteMapping("/instance/{instanceId}")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowCancellationReceipt> cancelInstance(@PathVariable String instanceId,@RequestBody Map<String,Object> body) {
        var keys=java.util.Set.of("commandId","expectedDefinitionId","expectedEngineRevision","expectedRequestRevision","expectedAuthorityStamp","reason");
        if(body==null||!keys.containsAll(body.keySet())||!body.keySet().containsAll(java.util.Set.of("commandId","expectedDefinitionId","expectedEngineRevision","expectedAuthorityStamp","reason")))
            throw new IllegalArgumentException("Exact cancellation command fields required");
        String commandId=cancellationText(body,"commandId",false);java.util.UUID id=java.util.UUID.fromString(commandId);
        if(!id.toString().equals(commandId))throw new IllegalArgumentException("Canonical cancellation command UUID required");
        var command=new com.tiny.platform.workflow.api.WorkflowCancellationCommand(id,cancellationText(body,"expectedDefinitionId",false),
            cancellationText(body,"expectedEngineRevision",false),cancellationText(body,"expectedRequestRevision",true),
            cancellationText(body,"expectedAuthorityStamp",false),cancellationText(body,"reason",false));
        return cancellationResult(()->processEngineService.cancelInstance(instanceId,command));
    }
    private static <T> ResponseEntity<T> cancellationResult(java.util.function.Supplier<T> operation){
        try{return ResponseEntity.ok(operation.get());}
        catch(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected
                |com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected denied){
            throw new org.springframework.security.access.AccessDeniedException("Current cancellation authority required",denied);
        }
    }
    private static String cancellationText(Map<String,Object> body,String field,boolean nullable){
        Object value=body.get(field);if(nullable&&value==null)return null;
        if(!(value instanceof String text))throw new IllegalArgumentException("Cancellation "+field+" must be text");return text;
    }

    // ------------------- 3. 任务管理 -------------------

    /**
     * 查询任务列表（按处理人）
     *
     * <p>{@code view} 选收件箱：shared=共享待办（可领取的候选池）、mine=我的待办（已指派给我）、
     * mixed=混合待办（两者并集）。不传时保持既有推断行为，任务列表页与既有集合不受影响。
     */
    @GetMapping("/tasks")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowTaskPage> tasks(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String processInstanceId,
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String view) {
        return ResponseEntity.ok(processEngineService.getTasks(
            new com.tiny.platform.workflow.api.WorkflowTaskQuery(name, processInstanceId, assignee, status, page, size, view)));
    }

    /**
     * 直接调用时的旧签名：不带视图，等价于不传 view 参数的请求。
     * 不加映射注解，Spring 只认上面那个带 {@code @GetMapping} 的方法。
     */
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowTaskPage> tasks(
            String name, String processInstanceId, String assignee, String status, int page, int size) {
        return tasks(name, processInstanceId, assignee, status, page, size, null);
    }

    /**
     * 领取任务
     */
    @PostMapping("/task/{taskId}/claim")
    public ResponseEntity<Map<String, Object>> claimTask(@PathVariable String taskId) {
        try {
            processEngineService.claimTask(taskId);
            return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "任务已领取"
            ));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected e) {
            throw new org.springframework.security.access.AccessDeniedException("Task claim denied", e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "error", e.getMessage() != null ? e.getMessage() : "未知错误"
            ));
        }
    }

    /**
     * 取消领取 / 放回候选池（WS-HumanTask release）。
     * 与审批决策「退回申请人」无关：不写单据状态，仅把当前办理人清空。
     */
    @PostMapping("/task/{taskId}/release")
    public ResponseEntity<Map<String, Object>> releaseTask(@PathVariable String taskId) {
        try {
            processEngineService.releaseTask(taskId);
            return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "任务已放回候选池"
            ));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected e) {
            throw new org.springframework.security.access.AccessDeniedException("Task release denied", e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "error", e.getMessage() != null ? e.getMessage() : "未知错误"
            ));
        }
    }

    /**
     * 完成任务
     */
    @PostMapping("/task/{taskId}/complete")
    public ResponseEntity<Map<String, Object>> completeTask(@PathVariable String taskId,
                               @RequestBody(required = false) Map<String, Object> variables,
        Authentication authentication) {
        try {
            Map<String, Object> result = processEngineService.executeTaskCompletion(taskId, command -> {
                WorkflowTaskContext taskContext = command.context();
                Map<String, Object> completeVariables = platformWorkflowBusinessDataValidationService
                    .prepareTaskCompleteVariables(taskContext, variables, authentication);
                workflowBusinessRequestService.authorizeTask(taskContext,completeVariables,authentication);
                if (workflowBusinessRequestService.isRejectDecision(completeVariables)
                    && workflowBusinessRequestService.isPlatformWorkflow(taskContext.processDefinitionKey())) {
                    workflowBusinessRequestService.rejectTask(taskContext, completeVariables, authentication);
                    command.terminateInstance();
                    return Map.of("success", true, "message", "任务已拒绝，流程实例已终止");
                }
                command.complete(completeVariables);
                workflowBusinessRequestService.finishTask(taskContext, completeVariables, authentication,
                    command.hasRemainingTasks());
                return Map.of("success", true, "message", "任务完成");
            });
            return ResponseEntity.ok(result);
        } catch (com.tiny.platform.workflow.api.WorkflowTaskEnded ended) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).body(Map.of(
                "success", false, "code", com.tiny.platform.workflow.api.WorkflowTaskEnded.CODE,
                "message", ended.getMessage()));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected e) {
            throw new org.springframework.security.access.AccessDeniedException("Task completion denied", e);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "error", e.getMessage() != null ? e.getMessage() : "未知错误"
            ));
        }
    }

    // ------------------- 4. 历史数据 -------------------

    /**
     * 查询历史流程实例
     */
    @GetMapping("/history/instances")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowHistoryPage<com.tiny.platform.workflow.api.WorkflowHistoryPage.Instance>> historyInstances(
            @RequestParam(required = false) String processInstanceId, @RequestParam(required = false) String processKey,
            @RequestParam(required = false) Boolean ended, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(processEngineService.listHistoricInstances(
            new com.tiny.platform.workflow.api.WorkflowHistoryQuery(processInstanceId,processKey,ended,page,size)));
    }
    @GetMapping("/history/tasks")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowHistoryPage<com.tiny.platform.workflow.api.WorkflowHistoryPage.Task>> historyTasks(
            @RequestParam String processInstanceId, @RequestParam(required = false) Boolean ended,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(processEngineService.listHistoricTasks(
            new com.tiny.platform.workflow.api.WorkflowHistoryQuery(processInstanceId,null,ended,page,size)));
    }

    @GetMapping("/engine/info")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowEngineInfo> engineInfo() {
        return ResponseEntity.ok(processEngineService.getEngineInfo());
    }

    /**
     * 健康检查
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> healthCheck() {
        return ResponseEntity.ok(Map.of(
            "status", "UP",
            "message", "流程引擎运行正常",
            "timestamp", System.currentTimeMillis()
        ));
    }

    // ------------------- 7. 流程设计器相关 -------------------

    /**
     * 获取流程定义列表
     */
    @GetMapping("/definitions")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowDefinitionPage> listProcessDefinitions(
            @RequestParam(required=false) String name,@RequestParam(required=false) String processKey,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ResponseEntity.ok(processEngineService.listProcessDefinitions(
            new com.tiny.platform.workflow.api.WorkflowDefinitionQuery(name,processKey,page,size)));
    }

    /**
     * 获取流程定义的 BPMN XML
     */
    @GetMapping("/definition/{processDefinitionId}/xml")
    public ResponseEntity<Map<String,Object>> getProcessDefinitionXml(@PathVariable String processDefinitionId) {
        return ResponseEntity.ok(Map.of("success",true,"bpmnXml",processEngineService.getProcessDefinitionXml(processDefinitionId)));
    }

    /** Deletes only this definition; live instances and sibling definitions never cascade. */
    @DeleteMapping("/definition/{processDefinitionId}")
    public ResponseEntity<Map<String,Object>> deleteProcessDefinition(@PathVariable String processDefinitionId) {
        processEngineService.deleteProcessDefinition(processDefinitionId);
        return ResponseEntity.ok(Map.of("success",true,"message","流程定义删除成功"));
    }

    @PostMapping("/validate")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowContentOperations.Result> validateBpmnXml(@RequestBody String xml) {
        return ResponseEntity.ok(contentOperations.validate(xml));
    }

    @PostMapping("/fix-validation-errors")
    public ResponseEntity<com.tiny.platform.workflow.api.WorkflowContentOperations.Result> fixBpmnValidationErrors(@RequestBody String xml) {
        return ResponseEntity.ok(contentOperations.normalize(xml));
    }

}
