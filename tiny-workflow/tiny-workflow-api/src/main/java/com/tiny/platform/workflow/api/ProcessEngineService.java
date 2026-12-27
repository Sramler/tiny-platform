package com.tiny.platform.workflow.api;

import java.util.Map;

/**
 * 流程引擎通用接口
 * SaaS 平台可支持多种 BPM 引擎（Camunda / Flowable / Activiti）
 */
public interface ProcessEngineService {

    // 部署管理
    WorkflowDeploymentReceipt deployProcess(WorkflowDeploymentCommand command);
    WorkflowDeploymentPage listDeployments(WorkflowDeploymentQuery query);
    void deleteDeployment(String deploymentId);

    // 流程实例
    <T> T prepareProcessStart(String processKey, java.util.function.Function<WorkflowProcessStart.Context, T> operation);
    <T> T executeProcessStart(String processKey, java.util.function.Function<WorkflowProcessStart, T> operation);
    WorkflowInstancePage listProcessInstances(WorkflowInstanceQuery query);
    void suspendInstance(String instanceId);
    void activateInstance(String instanceId);
    WorkflowCancellationPreview cancellationPreview(String instanceId);
    WorkflowCancellationReceipt cancelInstance(String instanceId, WorkflowCancellationCommand command);

    // 任务管理
    WorkflowTaskPage getTasks(WorkflowTaskQuery query);
    void claimTask(String taskId);
    /** Returns a task claimed by the current actor to the candidate pool (release / unclaim). */
    void releaseTask(String taskId);
    void completeTask(String taskId, Map<String, Object> variables);
    <T> T executeTaskCompletion(String taskId, java.util.function.Function<WorkflowTaskCompletion, T> operation);

    // 历史查询
    WorkflowHistoryPage<WorkflowHistoryPage.Instance> listHistoricInstances(WorkflowHistoryQuery query);
    WorkflowHistoryPage<WorkflowHistoryPage.Task> listHistoricTasks(WorkflowHistoryQuery query);

    // Engine identity is owned by the platform tenant domain, not a second Camunda identity CRUD.
    WorkflowEngineInfo getEngineInfo();

    // 流程定义管理
    WorkflowDefinitionPage listProcessDefinitions(WorkflowDefinitionQuery query);
    String getProcessDefinitionXml(String processDefinitionId);
    void deleteProcessDefinition(String processDefinitionId);
}
