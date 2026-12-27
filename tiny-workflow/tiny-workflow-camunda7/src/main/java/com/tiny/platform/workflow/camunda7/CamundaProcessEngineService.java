package com.tiny.platform.workflow.camunda7;

import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.workflow.api.WorkflowTaskContext;

import org.camunda.bpm.engine.*;
import org.camunda.bpm.engine.repository.Deployment;
import org.camunda.bpm.engine.repository.ProcessDefinitionQuery;
import org.camunda.bpm.engine.runtime.ProcessInstanceQuery;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.camunda.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Camunda 7 嵌入式引擎实现
 */
public class CamundaProcessEngineService implements ProcessEngineService {

    @Autowired
    private RepositoryService repositoryService;
    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private TaskService taskService;
    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskClaimExecutor taskClaimExecutor;

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskReleaseExecutor taskReleaseExecutor;

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceStateExecutor instanceStateExecutor;

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceQueryExecutor instanceQueryExecutor;

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowHistoryQueryExecutor historyQueryExecutor;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskQueryExecutor taskQueryExecutor;
    /** Decision sets published by process definitions; the default keeps direct construction usable. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private WorkflowTaskDecisionResolver taskDecisionResolver = new WorkflowTaskDecisionResolver(java.util.List.of());
    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskCompletionExecutor taskCompletionExecutor;
    @Autowired
    private HistoryService historyService;


    // ------------------- 部署管理 -------------------
    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentCreationExecutor deploymentCreationExecutor;

    @Override
    public com.tiny.platform.workflow.api.WorkflowDeploymentReceipt deployProcess(com.tiny.platform.workflow.api.WorkflowDeploymentCommand command) {
        return deploymentCreationExecutor.create(command);
    }

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentQueryExecutor deploymentQueryExecutor;

    @Override
    public com.tiny.platform.workflow.api.WorkflowDeploymentPage listDeployments(com.tiny.platform.workflow.api.WorkflowDeploymentQuery query) {
        return deploymentQueryExecutor.query(query);
    }

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDeploymentDeletionExecutor deploymentDeletionExecutor;

    @Override
    public void deleteDeployment(String deploymentId) {
        deploymentDeletionExecutor.delete(deploymentId);
    }

    // ------------------- 流程实例 -------------------
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowProcessStartExecutor processStartExecutor;

    @Override
    public <T> T prepareProcessStart(String processKey, java.util.function.Function<com.tiny.platform.workflow.api.WorkflowProcessStart.Context,T> operation) {
        return processStartExecutor.prepare(processKey,operation);
    }
    @Override
    public <T> T executeProcessStart(String processKey, java.util.function.Function<com.tiny.platform.workflow.api.WorkflowProcessStart,T> operation) {
        return processStartExecutor.execute(processKey,operation);
    }

    @Override
    public com.tiny.platform.workflow.api.WorkflowInstancePage listProcessInstances(com.tiny.platform.workflow.api.WorkflowInstanceQuery query) {
        return instanceQueryExecutor.query(query);
    }

    @Override
    public void suspendInstance(String instanceId) {
        instanceStateExecutor.suspend(instanceId);
    }

    @Override
    public void activateInstance(String instanceId) {
        instanceStateExecutor.activate(instanceId);
    }

    @Override
    public com.tiny.platform.workflow.api.WorkflowCancellationPreview cancellationPreview(String instanceId) {
        return instanceStateExecutor.cancellationPreview(instanceId);
    }
    @Override
    public com.tiny.platform.workflow.api.WorkflowCancellationReceipt cancelInstance(String instanceId,com.tiny.platform.workflow.api.WorkflowCancellationCommand command) {
        return instanceStateExecutor.cancel(instanceId,command);
    }

    // ------------------- 任务管理 -------------------
    @Override
    public com.tiny.platform.workflow.api.WorkflowTaskPage getTasks(com.tiny.platform.workflow.api.WorkflowTaskQuery query) {
        return taskDecisionResolver.apply(taskQueryExecutor.query(query));
    }

    @Override
    public void claimTask(String taskId) {
        taskClaimExecutor.claim(taskId);
    }

    @Override
    public void releaseTask(String taskId) {
        taskReleaseExecutor.release(taskId);
    }

    @Override
    public void completeTask(String taskId, Map<String, Object> variables) {
        taskCompletionExecutor.complete(taskId, variables);
    }

    @Override
    public <T> T executeTaskCompletion(String taskId, java.util.function.Function<com.tiny.platform.workflow.api.WorkflowTaskCompletion, T> operation) {
        return taskCompletionExecutor.execute(taskId, operation);
    }

    // ------------------- 历史数据 -------------------
    @Override
    public com.tiny.platform.workflow.api.WorkflowHistoryPage<com.tiny.platform.workflow.api.WorkflowHistoryPage.Instance> listHistoricInstances(com.tiny.platform.workflow.api.WorkflowHistoryQuery query) {
        return historyQueryExecutor.instances(query);
    }
    @Override
    public com.tiny.platform.workflow.api.WorkflowHistoryPage<com.tiny.platform.workflow.api.WorkflowHistoryPage.Task> listHistoricTasks(com.tiny.platform.workflow.api.WorkflowHistoryQuery query) {
        return historyQueryExecutor.tasks(query);
    }

    @Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowEngineReadExecutor engineReadExecutor;

    @Override
    public com.tiny.platform.workflow.api.WorkflowEngineInfo getEngineInfo() {
        return engineReadExecutor.read();
    }

    // ------------------- 流程定义管理 -------------------
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionQueryExecutor definitionQueryExecutor;
    @Override
    public com.tiny.platform.workflow.api.WorkflowDefinitionPage listProcessDefinitions(com.tiny.platform.workflow.api.WorkflowDefinitionQuery query) {
        return definitionQueryExecutor.query(query);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.workflow.camunda7.pbac.WorkflowDefinitionExecutor definitionExecutor;

    @Override
    public String getProcessDefinitionXml(String processDefinitionId) {
        return definitionExecutor.readXml(processDefinitionId);
    }

    @Override
    public void deleteProcessDefinition(String processDefinitionId) {
        definitionExecutor.delete(processDefinitionId);
    }

}
