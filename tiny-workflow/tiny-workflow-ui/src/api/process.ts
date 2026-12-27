import { workflowRequest, useWorkflowHost } from '../host'

export interface WorkflowCancellationPreview {
  instanceId: string; definitionId: string; engineRevision: string; requestRevision: string | null;
  subjectId: string; scopeType: 'PLATFORM' | 'TENANT'; scopeId: string | null;
  authorityStamp: string; authorityUntil: string; businessStatus: string | null;
}
export interface WorkflowCancellationCommand {
  commandId: string; expectedDefinitionId: string; expectedEngineRevision: string;
  expectedRequestRevision: string | null; expectedAuthorityStamp: string; reason: string;
}
export interface WorkflowCancellationReceipt {
  commandId: string; instanceId: string; definitionId: string; requestId: string | null; requestRevision: string | null;
  subjectId: string; scopeType: 'PLATFORM' | 'TENANT'; scopeId: string | null;
  cause: 'USER_CANCEL' | 'APPROVAL_REJECT'; businessStatus: 'CANCELLED' | 'REJECTED' | null; completedAt: string;
}

const request = workflowRequest

function syncTenantContextFromClaims(payload: unknown): void {
  useWorkflowHost().syncTenantContextFromClaims?.(payload)
}

function normalizeProcessPayload(payload: unknown): unknown {
  if (typeof FormData !== 'undefined' && payload instanceof FormData) {
    return Array.from(payload.entries())
      .map<[string, string | { name: string; size: number; type: string; lastModified: number }]>(
        ([key, value]) => {
        if (typeof value === 'string') {
          return [key, value]
        }
        return [
          key,
          {
            name: (value as File).name ?? '',
            size: (value as File).size ?? 0,
            type: (value as File).type ?? '',
            lastModified: (value as File).lastModified ?? 0,
          },
        ]
        },
      )
      .sort((left, right) => left[0].localeCompare(right[0]))
  }

  return payload
}

function withIdempotency(
  scope: string,
  payload?: unknown,
  config: Record<string, unknown> = {},
): Record<string, unknown> {
  return {
    ...config,
    idempotency: {
      scope,
      payload: normalizeProcessPayload(payload),
    },
  }
}

function withSubmitIdempotency(
  scope: string,
  payload?: unknown,
  config: Record<string, unknown> = {},
): Record<string, unknown> {
  return {
    ...config,
    idempotency: {
      scope,
      payload: normalizeProcessPayload(payload),
      mode: 'submit',
    },
  }
}

export interface ProcessDefinition {
  allowedActions: Array<'view' | 'read-xml' | 'start' | 'delete'>
  id: string
  key: string
  name: string
  version: number
  deploymentId: string
  /**
   * 所属租户ID（业务记录字段），不是当前活动租户上下文。
   */
  recordTenantId?: string
  suspended?: boolean
  created?: string
  description?: string
}

export interface DefinitionQuery { name?: string; processKey?: string; page?: number; size?: number }
export interface DefinitionPage { content: ProcessDefinition[]; totalElements: number; number: number; size: number }

export interface ProcessInstance {
  allowedActions: Array<'view' | 'suspend' | 'activate' | 'delete'>
  id: string
  processDefinitionId: string
  processDefinitionName?: string
  processKey?: string
  suspended?: boolean
  startTime?: string
  endTime?: string
  state?: string
  /**
   * 所属租户ID（业务记录字段），不是当前活动租户上下文。
   */
  recordTenantId?: string
  variables?: Record<string, unknown>
}

export interface InstanceQuery {
  instanceId?: string
  processKey?: string
  state?: 'active' | 'suspended'
  page: number
  size: number
}
export interface InstancePage {
  content: ProcessInstance[]
  totalElements: number
  number: number
  size: number
}

export interface Task {
  allowedActions: Array<'view' | 'claim' | 'complete' | 'release'>
  /**
   * 流程定义声明的可选审批决策值，按声明顺序渲染。
   * 为空时表示该流程未声明，页面按 APPROVE/RETURN 兜底。
   */
  allowedDecisions?: string[]
  processDefinitionKey?: string
  id: string
  name: string
  processInstanceId: string
  assignee?: string
  createTime: string
  dueDate?: string
  priority?: number
  /**
   * 所属租户ID（业务记录字段），不是当前活动租户上下文。
   */
  recordTenantId?: string
}

export interface Deployment {
  allowedActions: string[]
  id: string
  name: string
  source: string
  recordTenantId: string
  deploymentTime: string
}
export interface DeploymentQuery { name?: string; source?: string; page?: number; size?: number }
export interface DeploymentPage { content: Deployment[]; totalElements: number; number: number; size: number }

export interface ProcessInfo {
  deploymentName: string
  key: string
}

export interface WorkflowPreparedStart {
  confirmationId: string
  processDefinitionId: string
  inputHash: string
  scopeType: 'PLATFORM'
  recordTenantId: null
  preview: Record<string, unknown>
}
export interface StartProcessRequest {
  expectedDefinitionId: string
  processKey: string
  variables?: Record<string, unknown>
}

export interface CompleteTaskRequest {
  taskId: string
  variables?: Record<string, unknown>
}

export type ProcessModelScopeType = 'PLATFORM' | 'TENANT'
export type ProcessModelStatus = 'DRAFT' | 'VALIDATED' | 'DEPLOYED' | 'ARCHIVED'
export type ProcessModelValidationStatus = 'NOT_VALIDATED' | 'PASSED' | 'FAILED'
export type ProcessModelRuntimeState = 'NOT_DEPLOYED' | 'CURRENT_RUNTIME' | 'HISTORICAL_DEPLOYED'

export interface ProcessModel {
  id: number
  modelKey: string
  name: string
  description?: string
  scopeType: ProcessModelScopeType
  recordTenantId?: string | number | null
  status: ProcessModelStatus
  runtimeState: ProcessModelRuntimeState
  version: number
  bpmnXml?: string
  svg?: string
  allowedActions?: string[]
  validationStatus: ProcessModelValidationStatus
  validationSummary?: string
  deploymentId?: string
  processDefinitionId?: string
  processDefinitionKey?: string
  processDefinitionVersion?: number
  createdBy?: string
  createdAt?: string
  updatedBy?: string
  updatedAt?: string
  deployedBy?: string
  deployedAt?: string
  lockVersion: number
}

export interface ProcessModelGroup {
  modelKey: string
  name: string
  scopeType: ProcessModelScopeType
  recordTenantId?: string | number | null
  latestVersion: number
  latestDesignVersion: number
  latestStatus: ProcessModelStatus
  currentRuntimeVersion?: number | null
  currentDeploymentId?: string | null
  hasUndeployedChanges: boolean | null
  versionCount: number
  updatedAt?: string
  updatedBy?: string
  latestModel: ProcessModel
  versions: ProcessModel[]
}

export interface ProcessModelCreateRequest {
  modelKey?: string
  name?: string
  description?: string
  version?: number
  bpmnXml: string
  svg?: string
}

export interface ProcessModelUpdateRequest {
  name?: string
  description?: string
  bpmnXml: string
  svg?: string
  lockVersion: number
}

export interface ProcessModelValidationResponse {
  id: number
  valid: boolean
  message: string
  warnings: string[]
  validationStatus: ProcessModelValidationStatus
}

export interface ProcessModelDeployResponse {
  id: number
  deploymentId: string
  processDefinitionKey: string
  processDefinitionId?: string | null
  processDefinitionVersion?: number | null
  status: ProcessModelStatus
  message: string
}

export interface ProcessModelQuery { name?: string; modelKey?: string; page?: number; size?: number }
export interface ProcessModelPage<T> { content: T[]; totalElements: number; number: number; size: number }
export type ProcessModelSummary = Omit<ProcessModel, 'bpmnXml' | 'svg' | 'validationSummary'> & { allowedActions: string[] }

function listProcessModels(query: ProcessModelQuery = {}) {
  return request.get<ProcessModelPage<ProcessModelSummary>>('/process/models', { params: query })
}

function listProcessModelGroups(query: ProcessModelQuery = {}) {
  return request.get<ProcessModelPage<ProcessModelGroup>>('/process/models/groups', { params: query })
}

function getProcessModel(id: number) {
  return request.get<ProcessModel & { bpmnXml: string }>(`/process/models/${id}`)
}

function createProcessModel(data: ProcessModelCreateRequest) {
  return request.post<ProcessModel>(
    '/process/models',
    data,
  )
}

function saveProcessModel(id: number, data: ProcessModelUpdateRequest) {
  return request.put<ProcessModel>(
    `/process/models/${id}`,
    data,
  )
}

function validateProcessModel(id: number) {
  return request.post<ProcessModelValidationResponse>(`/process/models/${id}/validate`)
}

function deployProcessModel(id: number) {
  return request.post<ProcessModelDeployResponse>(`/process/models/${id}/deploy`, null)

}

function deleteProcessModel(id: number) {
  return request.delete<void>(`/process/models/${id}`)

}

export const processModelApi = {
  listModels: listProcessModels,
  listModelGroups: listProcessModelGroups,
  createModel: createProcessModel,
  getModel: getProcessModel,
  saveModel: saveProcessModel,
  validateModel: validateProcessModel,
  deployModel: deployProcessModel,
  deleteModel: deleteProcessModel,

  // Backward-compatible aliases for the initial 1.5 implementation.
  list: listProcessModels,
  create: createProcessModel,
  get: getProcessModel,
  update: saveProcessModel,
  validate: validateProcessModel,
  deploy: deployProcessModel,
  delete: deleteProcessModel,
}

// 流程定义管理
export interface WorkflowContentResult { success: boolean; valid: boolean; message: string; warnings: string[]; fixedBpmnXml: string | null }

function requireTenantWorkflowOperation() {
  if (useWorkflowHost().getCurrentPrincipal()?.activeScopeType === 'PLATFORM') throw new Error('该流程操作仅支持租户作用域')
}

export const processApi = {
  // 获取流程定义列表
  getProcessDefinitions: (query: DefinitionQuery) =>
    request.get<DefinitionPage>('/process/definitions', { params: query }),

  // 获取流程定义 XML
  getProcessDefinitionXml: (processDefinitionId: string) =>
    request.get<{ bpmnXml: string }>(`/process/definition/${processDefinitionId}/xml`),

  // 删除流程定义
  deleteProcessDefinition: (processDefinitionId: string) => {
    requireTenantWorkflowOperation()
    return request.delete<{ message: string }>(`/process/definition/${processDefinitionId}`)
  },

  // 验证 BPMN XML
  validateBpmnXml: (bpmnXml: string) =>
    request.post<WorkflowContentResult>('/process/validate', bpmnXml, {
      headers: { 'Content-Type': 'application/xml' },
    }),
}

// 流程部署记录管理（只读 + 删除；部署写入只走 processModelApi.deployModel，见设计文档 §12.1.1）
export const deploymentApi = {
  // 获取部署列表
  getDeployments: (query: DeploymentQuery = {}) =>
    request.get<DeploymentPage>('/process/deployments', { params: query }),

  // 删除部署
  deleteDeployment: (deploymentId: string) =>
    request.delete<{ message: string }>(`/process/deployment/${encodeURIComponent(deploymentId)}`),
}

// 流程实例管理
export const instanceApi = {
  prepareBusinessStart: (data: StartProcessRequest) => request.post<{ success: boolean; prepared: WorkflowPreparedStart }>(
    '/process/start', data.variables,
    { params: { processKey: data.processKey, expectedDefinitionId: data.expectedDefinitionId, phase: 'PREPARE' } },
  ),
  // 启动流程实例
  startProcess: (data: StartProcessRequest) =>
    request.post<{ instanceId: string; message: string }>(
      '/process/start',
      data.variables,
      { params: { processKey: data.processKey, expectedDefinitionId: data.expectedDefinitionId, phase: 'COMMIT' } },
    ),

  // 获取流程实例列表
  getProcessInstances: (query: InstanceQuery) =>
    request.get<InstancePage>('/process/instances', { params: query }),

  // 挂起流程实例
  suspendInstance: (instanceId: string) =>
    request.post<{ message: string }>(
      `/process/instance/${instanceId}/suspend`,
      null,
    ),

  // 激活流程实例
  activateInstance: (instanceId: string) =>
    request.post<{ message: string }>(
      `/process/instance/${instanceId}/activate`,
      null,
    ),

  cancellationPreview: (instanceId: string) => request.get<WorkflowCancellationPreview>(
    `/process/instance/${encodeURIComponent(instanceId)}/cancellation-preview`,
  ),
  cancelInstance: (instanceId: string, command: WorkflowCancellationCommand) => request.delete<WorkflowCancellationReceipt>(
    `/process/instance/${encodeURIComponent(instanceId)}`, { data: command },
  ),

  // 领取任务
  claimTask: (taskId: string) =>
    request.post<{ message: string }>(
      `/process/task/${taskId}/claim`,
      null,
      withSubmitIdempotency(`process-task:claim:${taskId}`, { taskId }),
    ),

  // 取消领取 / 放回候选池
  releaseTask: (taskId: string) =>
    request.post<{ message: string }>(
      `/process/task/${taskId}/release`,
      null,
      withSubmitIdempotency(`process-task:release:${taskId}`, { taskId }),
    ),

  // 完成任务
  completeTask: (taskId: string, variables: Record<string, unknown>) =>
    request.post<{ message: string }>(
      `/process/task/${taskId}/complete`,
      variables,
      withSubmitIdempotency(`process-task:complete:${taskId}`, { taskId, variables }),
    ),
}

// 任务管理
export interface TaskQuery {
  name?: string
  processInstanceId?: string
  assignee?: string
  status?: 'assigned' | 'unassigned'
  /**
   * 收件箱视图：shared=共享待办（可领取的候选池）、mine=我的待办（已指派给我）、
   * mixed=混合待办（两者并集）。不传时后端按既有规则推断，任务列表页行为不变。
   */
  view?: 'shared' | 'mine' | 'mixed'
  page: number
  size: number
}

export interface TaskPage {
  content: Task[]
  totalElements: number
  number: number
  size: number
}

export const taskApi = {
  // 获取任务列表
  getTasks: (query: TaskQuery) =>
    request.get<TaskPage>('/process/tasks', { params: query }),

  // 领取任务
  claimTask: (taskId: string) =>
    request.post<{ message: string }>(
      `/process/task/${taskId}/claim`,
      null,
      withSubmitIdempotency(`process-task:claim:${taskId}`, { taskId }),
    ),

  // 取消领取 / 放回候选池
  releaseTask: (taskId: string) =>
    request.post<{ message: string }>(
      `/process/task/${taskId}/release`,
      null,
      withSubmitIdempotency(`process-task:release:${taskId}`, { taskId }),
    ),

  // 完成任务
  completeTask: (data: CompleteTaskRequest) =>
    request.post<{ message: string }>(
      `/process/task/${data.taskId}/complete`,
      data.variables,
      withSubmitIdempotency(`process-task:complete:${data.taskId}`, data),
    ),
}

export interface HistoryQuery {
  processInstanceId?: string
  processKey?: string
  ended?: boolean
  page: number
  size: number
}
export interface HistoricInstance {
  id: string
  processDefinitionId: string
  processKey: string
  startTime: string | null
  endTime: string | null
  recordTenantId: string
  state: string
}
export interface HistoricTask {
  id: string
  name: string | null
  assignee: string | null
  processInstanceId: string
  startTime: string | null
  endTime: string | null
  recordTenantId: string
  state: string
}
export interface HistoryPage<T> {
  content: T[]
  totalElements: number
  number: number
  size: number
}
export const historyApi = {
  getHistoricInstances: (query: HistoryQuery) =>
    request.get<HistoryPage<HistoricInstance>>('/process/history/instances', { params: query }),
  getHistoricTasks: (query: { processInstanceId: string; ended?: boolean; page: number; size: number }) =>
    request.get<HistoryPage<HistoricTask>>('/process/history/tasks', { params: query }),
}

// 运维管理
export const maintenanceApi = {
  // 获取引擎信息
  getEngineInfo: () => request.get<{ engine: string; version: string }>('/process/engine/info'),

  // 健康检查
  healthCheck: () =>
    request.get<{ status: string; message: string; timestamp: number }>('/process/health'),
}
