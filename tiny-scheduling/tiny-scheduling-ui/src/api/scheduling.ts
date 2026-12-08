// scheduling.ts 企业级 CHAIN 调度相关 API 封装
import { useSchedulingHost } from '../host'

const request = new Proxy({} as ReturnType<typeof useSchedulingHost>['request'], {
  get(_target, property) {
    return useSchedulingHost().request[property as keyof ReturnType<typeof useSchedulingHost>['request']]
  },
})

export interface ExecutionLogRow {
  id: string; taskId: string | null; chainId?: string; runId?: string; name: string; executor: string;
  nodeType?: 'TASK' | 'SUBCHAIN' | 'GATEWAY' | 'JOIN' | 'START' | 'END'; childRunId?: string | number | null;
  status: string; dispatchStatus: string; attempt: number; worker?: string; source: string;
  dispatchState?: 'READY' | 'RETRY' | 'BLOCKED'; dispatchReason?: string | null; dispatchRevision?: string;
  dispatchAttempts?: string; dispatchNextAt?: string | null; dispatchFirstFailureAt?: string | null; dispatchLastFailureAt?: string | null;
  controlCleanup?: { state: 'READY' | 'RETRY' | 'BLOCKED' | 'DONE'; reason: string | null; revision: string;
    parentStateRevision: string; parentStatus: string; childRunId: string; attempts: string; nextAt: string | null;
    firstFailureAt: string | null; lastFailureAt: string | null } | null;
  createdAt: string; scheduledAt?: string; updatedAt?: string; message?: string;
}
export interface ExecutionLogAttempt { attempt: number; status: string; startTime?: string; endTime?: string; durationMs?: number; worker?: string; result?: string; error?: string }
export interface ExecutionLogEvent { id: string; attempt: number; event: string; message: string; traceId?: string; time: string }
export interface ExecutionLogDetail { diagnostic?: string; instance: ExecutionLogRow; attempts: ExecutionLogAttempt[]; selectedAttempt: number; handler?: { phase?: string; errorCode?: string; remoteId?: string }; events: ExecutionLogEvent[]; nextCursor: string; hasMore: boolean }
export function listExecutionLogs(params: Record<string, string | number | undefined>) {
  return runtimeRead('/scheduling/execution-log', { params: cleanParams(params) },'tasks') as Promise<{ content: ExecutionLogRow[]; totalElements: string }>
}
export function getExecutionLog(id: string, attempt?: number, after = '0') {
  return runtimeRead(`/scheduling/execution-log/${runControlId(id)}`, { params: { attempt, after } },'tasks') as Promise<ExecutionLogDetail>
}

export type ExecutionControlAction = 'PAUSE' | 'RESUME' | 'TERMINATE'
export interface ExecutionReconciliation {
  state: 'READY' | 'RETRY' | 'BLOCKED'; reason: string | null; attempts: number;
  nextAttemptAt: string | null; firstFailureAt: string | null; lastFailureAt: string | null;
}
export interface ExecutionControlStatus {
  enabled: boolean; supported: boolean; version: string; phase: string; executionEpoch: string;
  attemptNo: number; executionPhase: string; localExited: boolean; blockedReason: string;
  allowedActions: ExecutionControlAction[];
  reconciliation?: ExecutionReconciliation | null;
  pendingResult?: { eligible:boolean; resultDigest:string; reconcileRevision:string; disposition:string|null; receiptId:string|null; occupancyRetained:boolean; requiredAction:string } | null;
  capabilities: { protocolVersion: number; pauseMode: string; checkpointResumable: boolean;
    checkpointSchemaVersion: string | null; terminationMode: string; confirmationMode: string; checkpointPortable: boolean }
}
export async function getExecutionControl(id: string): Promise<ExecutionControlStatus> {
  const path=`/scheduling/execution-log/${runControlId(id)}/control`,context=schedulingReadContext('tasks')
  const status=await runtimeRead(path,undefined,'tasks') as ExecutionControlStatus
  if(context.key!==schedulingReadContext('tasks').key)throw new Error('控制查询身份或授权上下文已变化')
  const key=context.key+'|'+path,pending=runtimeIntents.get(key)
  // A verified, advanced CAS makes the old unknown command incapable of its first commit.
  // Its receipt may be retried server-side, but the next UI intent needs a new command UUID.
  if(pending && typeof status.version==='string' && /^(0|[1-9][0-9]{0,18})$/.test(status.version)){
    const expected=(JSON.parse(pending.digest) as {expectedVersion?:unknown}).expectedVersion
    if(typeof expected==='string' && /^(0|[1-9][0-9]{0,18})$/.test(expected) && BigInt(status.version)>BigInt(expected))runtimeIntents.delete(key)
  }
  return status
}
export function commandExecutionControl(id: string, payload: {action: ExecutionControlAction; expectedVersion: string; reason: string}) {
  if(!['PAUSE','RESUME','TERMINATE'].includes(payload.action)||!payload.reason.trim()||payload.reason.length>512||typeof payload.expectedVersion!=='string'||! /^(0|[1-9][0-9]{0,18})$/.test(payload.expectedVersion)||BigInt(payload.expectedVersion)>9223372036854775807n)throw new Error('执行控制命令无效')
  return runtimePost(`/scheduling/execution-log/${runControlId(id)}/control`,payload,schedulingReadContext('tasks'),'tasks') as Promise<ExecutionControlStatus>
}

export function discardExecutionResult(id:string,payload:{expectedVersion:string;reason:string;expectedAttempt:string;expectedExecutionEpoch:string;expectedReconcileRevision:string;expectedResultDigest:string}){
  for(const value of [payload.expectedVersion,payload.expectedAttempt,payload.expectedExecutionEpoch,payload.expectedReconcileRevision])if(typeof value!=='string'||!/^(0|[1-9][0-9]{0,18})$/.test(value)||BigInt(value)>9223372036854775807n)throw new Error('结果处置快照无效')
  if(!payload.reason.trim()||payload.reason.length>512||! /^[a-f0-9]{64}$/.test(payload.expectedResultDigest)||payload.expectedAttempt==='0'||payload.expectedExecutionEpoch==='0')throw new Error('结果处置意图无效')
  return runtimePost(`/scheduling/execution-log/${runControlId(id)}/control`,{...payload,action:'DISCARD_RESULT',resultDisposition:'DISCARD_AND_ISOLATE'},schedulingReadContext('tasks'),'tasks') as Promise<ExecutionControlStatus>
}

export interface SchedulingPageParams {
  current?: number
  pageSize?: number
}

export interface SchedulingTaskTypeListParams extends SchedulingPageParams {
  code?: string
  name?: string
}

export interface SchedulingTaskListParams extends SchedulingTaskTypeListParams {
  typeId?: number
}

export type SchedulingChainListParams = SchedulingTaskTypeListParams

export interface SchedulingAuditListParams extends SchedulingPageParams {
  objectType?: string
  action?: string
}

export interface SchedulingTaskTypePayload {
  code: string
  name: string
  description: string | null
  executor: string
  paramSchema: string | null
  defaultTimeoutSec: number
  defaultMaxRetry: number
  enabled: boolean
}
export interface SchedulingTaskTypeCreateCommand extends SchedulingTaskTypePayload { commandId: string }
export interface SchedulingTaskTypeUpdateCommand extends SchedulingTaskTypeCreateCommand { expectedRevision: string }
export interface SchedulingTaskTypeDeleteCommand { commandId: string; expectedRevision: string }
export interface SchedulingTaskTypeResult { id: string; revision: string }

export interface SchedulingTaskPayload {
  code: string; name: string; description: string | null; executor: string; owner: string | null
  params: string; paramSchema: string | null; timeoutSec: number; maxRetry: number; retryPolicy: string | null
  blockStrategy: 'WAIT' | 'DISCARD' | 'COVER'; routeStrategy: string; enabled: boolean
  scheduleType: 'NONE' | 'CRON' | 'FIX_RATE'; autoScheduleEnabled: boolean
  scheduleConfig: string; scheduleTimezone: string; misfireStrategy: 'DO_NOTHING' | 'FIRE_ONCE_NOW'; executionAuthorityUntil: string | null
}
export interface SchedulingTaskCreateCommand { commandId: string; definition: SchedulingTaskPayload }
export interface SchedulingTaskUpdateCommand extends SchedulingTaskCreateCommand { expectedRevision: string }
export interface SchedulingTaskDeleteCommand { commandId: string; expectedRevision: string }
export interface SchedulingTaskResult { id: string; revision: string }

export interface SchedulingChainPayload {
  code: string; name: string; description: string | null; enabled: boolean
  cronExpression: string | null; cronTimezone: string; fixedRateSeconds: number | null
  executionStrategy: 'NEW' | 'RESUME_TODAY' | 'RESUME_LATEST'
  misfireStrategy: 'DO_NOTHING' | 'FIRE_ONCE_NOW'; failureScheduleStrategy: 'CONTINUE' | 'STOP'
  chainParams: string; parameterStrategy: 'MERGE' | 'NONE'; batchDateOffset: number; executionAuthorityUntil: string | null
}
export interface SchedulingChainCreateCommand { commandId: string; definition: SchedulingChainPayload }
export interface SchedulingChainUpdateCommand extends SchedulingChainCreateCommand { expectedRevision: string }
export interface SchedulingChainDeleteCommand { commandId: string; expectedRevision: string }
export interface SchedulingChainResult { id: string; revision: string }

export interface SchedulingAuditRecord {
  id: string
  recordTenantId: string | null
  objectType: string
  objectId: string | null
  action: string
  performedBy: string | null
  createdAt: string
}

export interface WorkerPoolStatus {
  available: boolean
  core?: number
  max?: number
  active?: number
  queued?: number
  queueRemaining?: number
  shutdown?: boolean
  rejectionPolicy?: string
}

export interface SchedulingRuntimeNode {
  applicationId: string
  workerId: string
  heartbeatAt: string
  status: string
  runtime: {
    process?: { hostName: string; pid: string; startedAt: string }
    worker: { enabled: boolean; accepting: boolean; executionPool: WorkerPoolStatus; dispatchPool: WorkerPoolStatus }
    scanner: { enabled: boolean; lastSuccessAt: string; failureCount: number | string }
    quartz: { instanceId?: string; name?: string; state: string }
    capabilities: Record<string, string[]>
  }
}

export interface QuartzClusterStatus {
  runtimeNodes?: SchedulingRuntimeNode[]
  platformBacklog?: { dueSchedules: number | string; oldestDueSeconds: number | string; pendingExecutions: number | string }
  observedAt?: string
  schedulerNodes?: { instanceId: string; lastCheckinEpochMs: number | string; checkinIntervalMs: number | string; status: string }[]
  workerNodes?: { workerId: string; nodeName: string; heartbeatAt: string; activeExecutions: number | string; status: string }[]
  failureAlerts?: { instanceId: string|number | string; taskId: number | string; runId?: number | string; kind: string }[]
  blockedAlerts?: { instanceId: string|number | string; taskId: number | string; runId?: number | string; kind: string }[]
  notificationMode?: string
  legacyTaskPolicyCount?: number | string
  schedulerName?: string
  schedulerInstanceId?: string
  isClustered?: boolean
  isStarted?: boolean
  isInStandbyMode?: boolean
  numberOfJobsExecuted?: number
  schedulerStarted?: string
  clusterMode?: string
  status?: string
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
      payload,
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
      payload,
      mode: 'submit',
    },
  }
}

// ==================== TaskType - 任务类型 ====================

// 仅保留有值的查询参数，避免向后端传递 undefined / 空串。
function cleanParams(p: Record<string, any>): Record<string, any> {
  const out: Record<string, any> = {}
  for (const k of Object.keys(p)) {
    const v = p[k]
    if (v !== undefined && v !== null && v !== '') out[k] = v
  }
  return out
}

// 分页查询任务类型列表
export async function taskTypeList(params: SchedulingTaskTypeListParams) {
  const apiParams = cleanParams({
    page: (params.current || 1) - 1,
    size: params.pageSize || 10,
    code: params.code,
    name: params.name,
  })
  const context = schedulingReadContext('task-types')
  return request.get(context.path, { params: apiParams }).then((res: any) => {
    if (context.key !== schedulingReadContext('task-types').key) throw new Error('任务类型上下文已变化')
    return {
      records: res.content || [],
      total: Number(res.totalElements) || 0,
    }
  })
}

function taskTypeIdentifier(id: number | string): string {
  const key = String(id)
  if (!/^[1-9][0-9]{0,18}$/.test(key) || BigInt(key) > 9223372036854775807n || (typeof id === 'number' && !Number.isSafeInteger(id))) throw new Error('任务类型标识无效')
  return key
}
async function taskTypeMutation(method: 'post' | 'put' | 'delete', id: number | string | null, command: SchedulingTaskTypeCreateCommand | SchedulingTaskTypeUpdateCommand | SchedulingTaskTypeDeleteCommand) {
  const context = schedulingReadContext('task-types')
  const path = id == null ? context.path : `${context.path}/${taskTypeIdentifier(id)}`
  const result = method === 'delete' ? await request.delete<SchedulingTaskTypeResult>(path, {data:command}) : await request[method]<SchedulingTaskTypeResult>(path, command)
  if (context.key !== schedulingReadContext('task-types').key) throw new Error('任务类型命令上下文已变化')
  return result
}
export function createTaskType(command: SchedulingTaskTypeCreateCommand) { return taskTypeMutation('post', null, command) }
export function updateTaskType(id: number | string, command: SchedulingTaskTypeUpdateCommand) { return taskTypeMutation('put', id, command) }
export function deleteTaskType(id: number | string, command: SchedulingTaskTypeDeleteCommand) { return taskTypeMutation('delete', id, command) }

// 查看任务类型详情
export async function getTaskType(id: number | string) {
  const key = taskTypeIdentifier(id)
  const context = schedulingReadContext('task-types')
  const result = await request.get<any>(`${context.path}/${key}`)
  if (context.key !== schedulingReadContext('task-types').key) throw new Error('任务类型上下文已变化')
  return { ...result.record, description: result.description, paramSchema: result.paramSchema }
}

function schedulingReadContext(resource: 'executors' | 'task-types' | 'tasks' | 'chains') {
    const host = useSchedulingHost(), user = host.getCurrentUser(), tenant = host.getActiveTenantId()
    if (!user || (user.id ?? user.userId) == null) throw new Error('调度查询需要当前身份')
    const platform = user.activeScopeType === 'PLATFORM'
    if (platform ? user.activeTenantId != null || user.activeScopeId != null || tenant != null
      : user.activeScopeType !== 'TENANT' || tenant == null || String(user.activeTenantId) !== String(tenant) || String(user.activeScopeId) !== String(tenant)) throw new Error('调度查询作用域无效')
    return { path: `${platform ? '/platform' : '/sys'}/scheduling/${resource}`,
      key: JSON.stringify([user.id, user.userId, user.activeScopeType, user.activeScopeId, user.activeTenantId, tenant, user.permissionsVersion, [...host.getAuthorities()].sort()]) }
  }

// 获取已注册执行器标识列表（供任务类型表单下拉选择）
export interface JobHandlerCapability { id: string; mode: 'BEAN' | 'SHELL' | 'HTTP' | 'GRPC'; resultMode: 'SYNC' | 'CALLBACK' | 'POLL'; queryable: boolean; cancellable: boolean }
export function getExecutors(): Promise<string[]>
export function getExecutors(capabilities: true): Promise<JobHandlerCapability[]>
export async function getExecutors(capabilities?: boolean) {
  const context = schedulingReadContext('executors')
  const result = await request.get<JobHandlerCapability[]>(context.path)
  if (context.key !== schedulingReadContext('executors').key) throw new Error('执行器目录上下文已变化')
  return capabilities ? result : result.map(item => item.id)
}

function clusterContext() {
  const host = useSchedulingHost(), user = host.getCurrentUser()
  if (!user || user.id == null || user.activeScopeType !== 'PLATFORM' || user.activeScopeId != null || user.activeTenantId != null || host.getActiveTenantId() != null || !host.getAuthorities().includes('platform:scheduling:cluster:read')) throw new Error('当前平台监控权限不可用')
  return JSON.stringify([user.id, user.activeScopeType, user.activeScopeId, user.permissionsVersion, [...host.getAuthorities()].sort()])
}
export async function getSchedulingCluster() {
  const context = clusterContext()
  const result = await request.get<QuartzClusterStatus>('/platform/scheduling/cluster')
  if (context !== clusterContext()) throw new Error('监控上下文已变化')
  return result
}

// ==================== Task - 任务实例定义 ====================

// 分页查询任务列表
export async function taskList(params: SchedulingTaskListParams) {
  const apiParams = cleanParams({
    page: (params.current || 1) - 1,
    size: params.pageSize || 10,
    typeId: params.typeId,
    code: params.code,
    name: params.name,
  })
  const context = schedulingReadContext('tasks')
  return request.get(context.path, { params: apiParams }).then((res: any) => {
    if (context.key !== schedulingReadContext('tasks').key) throw new Error('任务上下文已变化')
    return {
      records: res.content || [],
      total: Number(res.totalElements) || 0,
    }
  })
}

async function taskMutation(method: 'post' | 'put' | 'delete', id: number | string | null, command: SchedulingTaskCreateCommand | SchedulingTaskUpdateCommand | SchedulingTaskDeleteCommand) {
  const context = schedulingReadContext('tasks')
  const path = id == null ? context.path : `${context.path}/${taskTypeIdentifier(id)}`
  const result = method === 'delete' ? await request.delete<SchedulingTaskResult>(path, {data:command}) : await request[method]<SchedulingTaskResult>(path, command)
  if (context.key !== schedulingReadContext('tasks').key) throw new Error('任务命令上下文已变化')
  return result
}
export function createTask(command: SchedulingTaskCreateCommand) { return taskMutation('post', null, command) }
export function updateTask(id: number | string, command: SchedulingTaskUpdateCommand) { return taskMutation('put', id, command) }
export function deleteTask(id: number | string, command: SchedulingTaskDeleteCommand) { return taskMutation('delete', id, command) }

// 查看任务详情
export async function getTask(id: number | string) {
  const context = schedulingReadContext('tasks')
  const result = await request.get<any>(`${context.path}/${taskTypeIdentifier(id)}`)
  if (context.key !== schedulingReadContext('tasks').key) throw new Error('任务上下文已变化')
  return {...result.record, description:result.description, params:result.params, paramSchema:result.paramSchema, retryPolicy:result.retryPolicy}
}

// 查询任务默认参数
export async function triggerTask(id: string|number) {
  const context=schedulingReadContext('tasks'),detail=await getTask(id)
  return runtimePost(`/scheduling/task/${taskTypeIdentifier(id)}/trigger`,{expectedTaskRevision:String(detail.revision)},context,'tasks')
}

export function listTaskRuns(id: string|number, page = 0, size = 10) {
  return runtimeRead(`/scheduling/task/${runControlId(id)}/runs`, { params: { page, size } },'tasks')
}

// ==================== CHAIN（编排流程） ====================

// 分页查询 CHAIN 列表
export interface SchedulingChainListRecord extends Omit<SchedulingChainPayload, 'description' | 'chainParams'> {
  id: string; revision: string; recordTenantId: string | null; createdBy: string | null
  currentVersionId: string | null; currentVersionNo: number | null; draftVersionNo: number | null
  publicationStatus: 'UNPUBLISHED' | 'PUBLISHED'
}
export async function chainList(params: SchedulingChainListParams) {
  const context = schedulingReadContext('chains')
  const result = await request.get<any>(context.path, {params: cleanParams({page:(params.current || 1)-1,size:params.pageSize || 10,code:params.code,name:params.name})})
  if (context.key !== schedulingReadContext('chains').key) throw new Error('任务链查询上下文已变化')
  return {records:(result.content || []) as SchedulingChainListRecord[],total:Number(result.totalElements) || 0}
}
async function chainMutation(method:'post'|'put'|'delete', id:string|number|null, command:SchedulingChainCreateCommand|SchedulingChainUpdateCommand|SchedulingChainDeleteCommand) {
  const context=schedulingReadContext('chains'), path=id==null?context.path:`${context.path}/${taskTypeIdentifier(id)}`
  const result=method==='delete'?await request.delete<SchedulingChainResult>(path,{data:command}):await request[method]<SchedulingChainResult>(path,command)
  if(context.key!==schedulingReadContext('chains').key)throw new Error('任务链命令上下文已变化')
  return result
}
export function createChain(command:SchedulingChainCreateCommand){return chainMutation('post',null,command)}
export function updateChain(id:string|number,command:SchedulingChainUpdateCommand){return chainMutation('put',id,command)}
export function deleteChain(id:string|number,command:SchedulingChainDeleteCommand){return chainMutation('delete',id,command)}
export async function getChain(id:string|number){
  const context=schedulingReadContext('chains'),key=taskTypeIdentifier(id)
  const result=await request.get<any>(`${context.path}/${key}`)
  if(context.key!==schedulingReadContext('chains').key)throw new Error('任务链详情上下文已变化')
  return {...result.record,description:result.description,chainParams:result.chainParams}
}

// ==================== Native CHAIN Version ====================
export interface SchedulingChainGraphPayload {
  definition: {editor:'diagram-js';controlFlow:import('../components/chainFlow').ChainControlFlow}
  nodes: Array<{nodeCode:string;nodeType:'TASK'|'SUBCHAIN'|'GATEWAY'|'JOIN';taskId:string|null;childVersionId:string|null;name:string;overrideParams:Record<string,unknown>|null;timeoutSec:number|null;maxRetry:number|null;parallelGroup:string|null;meta:Record<string,unknown>|null;controlConfig:Record<string,unknown>|null}>
  edges: Array<{fromNodeCode:string;toNodeCode:string;condition:Record<string,unknown>|null}>
}
export interface ChainVersionPayload {commandId:string;expectedChainRevision:string;expectedRevision?:string;graph?:SchedulingChainGraphPayload}
export interface SchedulingChainVersionResult {id:string;revision:string;chainRevision:string;status:'DRAFT'|'ACTIVE'|'ARCHIVED'|'DELETED'}
export interface SchedulingChainVersionRecord {id:string;revision:string;publishedBodyRevision:string|null;chainId:string;chainRevision:string;versionNo:string;status:'DRAFT'|'ACTIVE'|'ARCHIVED';createdBy:string|null;activatedAt:string|null}
export interface SchedulingChainVersionDetail extends SchedulingChainVersionRecord {definition:string;viewport:string|null;viewportRevision:string;nodes:Array<import('../components/chainGraph').ChainNode & {readonly id:string}>;edges:import('../components/chainGraph').ChainEdge[]}
function chainVersionPath(chainId:string|number,versionId?:string|number){const context=schedulingReadContext('chains');return {...context,path:`${context.path}/${taskTypeIdentifier(chainId)}/versions${versionId==null?'':`/${taskTypeIdentifier(versionId)}`}`}}
async function versionMutation(verb:'create'|'update'|'publish'|'archive'|'delete',chainId:string|number,versionId:string|number|undefined,command:ChainVersionPayload){
  const context=chainVersionPath(chainId,versionId),path=context.path+(['publish','archive'].includes(verb)?`/${verb}`:'')
  const result=verb==='delete'?await request.delete<SchedulingChainVersionResult>(path,{data:command}):verb==='update'?await request.put<SchedulingChainVersionResult>(path,command):await request.post<SchedulingChainVersionResult>(path,command)
  if(context.key!==schedulingReadContext('chains').key)throw new Error('任务链版本命令上下文已变化')
  return result
}
export function createChainVersion(chainId:string|number,command:ChainVersionPayload){return versionMutation('create',chainId,undefined,command)}
export function updateChainVersion(chainId:string|number,versionId:string|number,command:ChainVersionPayload){return versionMutation('update',chainId,versionId,command)}
export function publishChainVersion(chainId:string|number,versionId:string|number,command:ChainVersionPayload){return versionMutation('publish',chainId,versionId,command)}
export function archiveChainVersion(chainId:string|number,versionId:string|number,command:ChainVersionPayload){return versionMutation('archive',chainId,versionId,command)}
export function deleteChainVersion(chainId:string|number,versionId:string|number,command:ChainVersionPayload){return versionMutation('delete',chainId,versionId,command)}
export async function getChainVersion(chainId:string|number,versionId:string|number):Promise<SchedulingChainVersionDetail>{
  const context=chainVersionPath(chainId,versionId),result=await request.get<any>(context.path)
  if(context.key!==schedulingReadContext('chains').key)throw new Error('任务链版本正文上下文已变化')
  return {...result.record,definition:result.definition,viewport:result.viewport,viewportRevision:result.viewportRevision,nodes:result.nodes,edges:result.edges}
}
export async function listChainVersions(chainId:string|number):Promise<SchedulingChainVersionRecord[]>{
  const context=chainVersionPath(chainId),result=await request.get<any>(context.path,{params:{page:0,size:200}})
  if(context.key!==schedulingReadContext('chains').key)throw new Error('任务链版本列表上下文已变化')
  return result.content || []
}
export interface SchedulingChainViewportPayload {commandId:string;expectedVersionRevision:string;expectedViewportRevision:string;viewport:{x:number;y:number;scale:number}|null}
export async function updateChainViewport(chainId:string|number,versionId:string|number,command:SchedulingChainViewportPayload){const context=chainVersionPath(chainId,versionId),result=await request.put<{versionId:string;viewportRevision:string}>(`${context.path}/viewport`,command);if(context.key!==schedulingReadContext('chains').key)throw new Error('个人视角命令上下文已变化');return result}
export function buildChainGraphPayload(nodes:import('../components/chainGraph').ChainNode[],edges:import('../components/chainGraph').ChainEdge[],flow:import('../components/chainFlow').ChainControlFlow):SchedulingChainGraphPayload {
  const object=(value:string|undefined):Record<string,unknown>|null=>{if(value==null||value==='')return null;const result=JSON.parse(value);if(!result||Array.isArray(result)||typeof result!=='object')throw new Error('节点及连线配置必须为 JSON 对象');return result}
  return {definition:{editor:'diagram-js',controlFlow:{version:1,start:flow.start,end:flow.end,edges:flow.edges.map(edge=>({fromNodeCode:edge.fromNodeCode,toNodeCode:edge.toNodeCode}))}},
    nodes:nodes.map(node=>({nodeCode:node.nodeCode,nodeType:node.nodeType||'TASK',taskId:node.taskId==null?null:taskTypeIdentifier(node.taskId),childVersionId:node.childVersionId==null?null:taskTypeIdentifier(node.childVersionId),name:node.name||'',overrideParams:object(node.overrideParams),timeoutSec:node.timeoutSec??null,maxRetry:node.maxRetry??null,parallelGroup:node.parallelGroup||null,meta:object(node.meta),controlConfig:object(node.controlConfig)})),edges:edges.map(edge=>({fromNodeCode:edge.fromNodeCode,toNodeCode:edge.toNodeCode,condition:object(edge.condition)}))}
}

// ==================== CHAIN 调度触发/控制 ====================

// 触发整个 CHAIN 执行
export async function triggerChain(chainId: string|number) {
  const context=schedulingReadContext('chains'),root=await getChain(chainId),versions=await listChainVersions(chainId),active=versions.filter(v=>v.status==='ACTIVE'&&v.activatedAt)
  if(active.length!==1 || active[0]!.publishedBodyRevision==null)throw new Error('必须选择唯一已发布激活版本')
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/trigger`,{expectedRootRevision:String(root.revision),versionId:active[0]!.id,expectedPublishedBodyRevision:active[0]!.publishedBodyRevision},context,'chains')
}

// 强制停止 CHAIN 执行

export async function stopChainRun(chainId:string|number,runId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId)
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/stop`,{expectedRunRevision:String(run.revision)},context,'chains')
}

export interface ChainRunControlStatus {
  runStatus: string
  version: string
  phase: 'NONE' | 'PAUSING' | 'PAUSED' | 'RESUMED'
  inheritedPause: boolean
  activeExecutions: number
}

function runControlId(value: string | number): string {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('Unsafe run control ID')
  const text = String(value)
  if (!/^[1-9][0-9]{0,18}$/.test(text) || BigInt(text) > 9223372036854775807n) throw new Error('Invalid run control ID')
  return text
}

function chainRunControlPath(chainId: string | number, runId: string | number, expectedScope?: 'PLATFORM' | 'TENANT') {
  schedulingReadContext('chains')
  const scope = useSchedulingHost().getCurrentUser()?.activeScopeType
  if (expectedScope && scope !== expectedScope) throw new Error('运行控制作用域已变化')
  return `${scope === 'PLATFORM' ? '/platform' : ''}/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/control`
}

export function getChainRunControl(chainId: string | number, runId: string | number, expectedScope?: 'PLATFORM' | 'TENANT') {
  return request.get(chainRunControlPath(chainId, runId, expectedScope)) as Promise<ChainRunControlStatus>
}

export function submitChainRunControl(chainId: string | number, runId: string | number, command: {
  commandId: string; action: 'PAUSE' | 'RESUME'; expectedVersion: string; reason: string
}, expectedScope?: 'PLATFORM' | 'TENANT') {
  if (!['PAUSE', 'RESUME'].includes(command.action) || typeof command.expectedVersion !== 'string' || !/^(0|[1-9][0-9]{0,18})$/.test(command.expectedVersion) || BigInt(command.expectedVersion) > 9223372036854775807n) throw new Error('Invalid control selection')
  const { action, ...body } = command
  return request.post(`${chainRunControlPath(chainId, runId, expectedScope)}/${action.toLowerCase()}`, body) as Promise<ChainRunControlStatus>
}

// 对失败的 CHAIN 进行整体重试

// 对指定失败运行进行重试
export async function retryChainRun(chainId:string|number,runId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId)
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/retry`,{expectedRunRevision:String(run.revision)},context,'chains')
}

// ==================== CHAIN 节点调度 ====================

// 单独触发节点执行

export async function triggerChainRunNode(chainId:string|number,runId:string|number,nodeId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId),instance:any=await currentNodeAttempt(chainId,run,nodeId)
  if(!instance?.id || instance.commandRevision==null)throw new Error('必须选择当前节点尝试和修订号')
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/node/${runControlId(nodeId)}/trigger`,{expectedRunRevision:String(run.revision),instanceId:String(instance.id),expectedInstanceRevision:String(instance.commandRevision)},context,'chains')
}

// 对失败节点重试

export async function retryChainRunNode(chainId:string|number,runId:string|number,nodeId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId),instance:any=await currentNodeAttempt(chainId,run,nodeId)
  if(!instance?.id || instance.commandRevision==null)throw new Error('必须选择当前节点尝试和修订号')
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/node/${runControlId(nodeId)}/retry`,{expectedRunRevision:String(run.revision),instanceId:String(instance.id),expectedInstanceRevision:String(instance.commandRevision)},context,'chains')
}

// 暂停节点

export async function pauseChainRunNode(chainId:string|number,runId:string|number,nodeId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId),instance:any=await currentNodeAttempt(chainId,run,nodeId)
  if(!instance?.id || instance.commandRevision==null)throw new Error('必须选择当前节点尝试和修订号')
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/node/${runControlId(nodeId)}/pause`,{expectedRunRevision:String(run.revision),instanceId:String(instance.id),expectedInstanceRevision:String(instance.commandRevision)},context,'chains')
}

// 恢复节点

export async function resumeChainRunNode(chainId:string|number,runId:string|number,nodeId:string|number) {
  const context=schedulingReadContext('chains'),run:any=await getChainRun(chainId,runId),instance:any=await currentNodeAttempt(chainId,run,nodeId)
  if(!instance?.id || instance.commandRevision==null)throw new Error('必须选择当前节点尝试和修订号')
  return runtimePost(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/node/${runControlId(nodeId)}/resume`,{expectedRunRevision:String(run.revision),instanceId:String(instance.id),expectedInstanceRevision:String(instance.commandRevision)},context,'chains')
}

// ==================== 运行历史 ====================

// 查询 CHAIN 运行历史（支持状态、触发类型、运行编号、开始时间范围）
export function getChainRuns(chainId: string|number | undefined, params: any) {
  const apiParams: { [key: string]: any } = {
    page: (params.current || 1) - 1,
    size: params.pageSize || 10,
  }
  if (params.status != null && params.status !== '') apiParams.status = params.status
  if (params.triggerType != null && params.triggerType !== '')
    apiParams.triggerType = params.triggerType
  if (params.runNo != null && params.runNo !== '') apiParams.runNo = params.runNo
  if (params.startTimeFrom != null && params.startTimeFrom !== '')
    apiParams.startTimeFrom = params.startTimeFrom
  if (params.startTimeTo != null && params.startTimeTo !== '')
    apiParams.startTimeTo = params.startTimeTo
  return runtimeRead(chainId == null ? '/scheduling/chain/runs' : `/scheduling/chain/${runControlId(chainId)}/runs`, { params: apiParams },'chains').then((res: any) => {
    return {
      records: res.content || [],
      total: Number(res.totalElements) || 0,
    }
  })
}

// CHAIN 运行统计（Run 级别：total/success/failed/avgDurationMs/p95/p99）
export function getChainStats(chainId: string|number) {
  return runtimeRead(`/scheduling/chain/${runControlId(chainId)}/stats`,undefined,'chains')
}

// 查看 CHAIN 单次运行详情
export function getChainRun(chainId: string|number, runId: string|number) {
  return runtimeRead(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}`,undefined,'chains')
}

// 查看该次运行的所有节点执行记录
export async function getChainRunNodes(chainId: string|number, runId: string|number) {
  const context=schedulingReadContext('chains'),records:any[]=[]
  for(let page=0;page<11;page++){
    const result:any=await request.get(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/nodes`,{params:{page,size:200}})
    if(context.key!==schedulingReadContext('chains').key)throw new Error('运行节点授权上下文已变化')
    if(!result||!Array.isArray(result.content)||result.content.length>200||result.number!==page||result.size!==200||typeof result.totalElements!=='string'||! /^(0|[1-9][0-9]*)$/.test(result.totalElements)||BigInt(result.totalElements)>2048n)throw new Error('运行节点分页无效')
    records.push(...result.content)
    if(BigInt(records.length)>=BigInt(result.totalElements))return records
    if(!result.content.length)throw new Error('运行节点分页未完成')
  }
  throw new Error('运行节点超过支持上限')
}

// 查看单节点执行详情
export function getChainRunNode(chainId: string|number, runId: string|number, nodeId: string|number) {
  return runtimeRead(`/scheduling/chain/${runControlId(chainId)}/run/${runControlId(runId)}/node/${runControlId(nodeId)}`,undefined,'chains')
}

// 查看任务实例执行日志
export function getTaskInstanceLog(instanceId: string|number) {
  return runtimeRead(`/scheduling/task-instance/${runControlId(instanceId)}/log`,undefined,'tasks')
}

// ==================== 审计与监控 ====================

const auditId = (value: unknown): string => {
  if (typeof value !== 'string' || !/^[1-9][0-9]{0,18}$/.test(value) || BigInt(value) > 9223372036854775807n) throw new Error('审计标识无效')
  return value
}
function auditScope(platform: boolean) {
  if (typeof platform !== 'boolean') throw new Error('必须明确审计作用域')
  const host = useSchedulingHost(), user = host.getCurrentUser()
  const tenant = host.getActiveTenantId()
  if (!user || user.activeScopeType !== (platform ? 'PLATFORM' : 'TENANT') || (platform ? tenant != null || user.activeScopeId != null : tenant == null || String(tenant) !== String(user.activeScopeId))) throw new Error('审计作用域已变化')
  auditId(String(user.id))
  return { path: `${platform ? '/platform' : '/sys'}/scheduling/audits`, tenant: platform ? null : auditId(String(tenant)), key: JSON.stringify([user.id, user.activeScopeType, user.activeScopeId, tenant, user.permissionsVersion, [...host.getAuthorities()].sort()]) }
}
function auditRecord(value: unknown, tenant: string | null): SchedulingAuditRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('审计响应无效')
  const row = value as Record<string, unknown>
  const required = ['id', 'objectType', 'action', 'createdAt']
  const nullable = ['recordTenantId', 'objectId', 'performedBy']
  if (required.some(key => !(key in row)) || Object.keys(row).some(key => !required.includes(key) && !nullable.includes(key))) throw new Error('审计响应字段不符合契约')
  // Web Jackson 的 NON_NULL 会省略可空字段；仅对 DTO 明确可空的三个字段补回 null。
  const record: Record<string, unknown> = { ...row, recordTenantId: row.recordTenantId ?? null, objectId: row.objectId ?? null, performedBy: row.performedBy ?? null }
  auditId(record.id)
  if (record.recordTenantId !== tenant) throw new Error('审计归属与当前作用域不一致')
  for (const key of ['objectType', 'action', 'createdAt']) if (typeof record[key] !== 'string' || !record[key]) throw new Error('审计响应无效')
  for (const key of ['objectId', 'performedBy']) if (record[key] !== null && typeof record[key] !== 'string') throw new Error('审计响应无效')
  return record as unknown as SchedulingAuditRecord
}
export async function auditList(params: SchedulingAuditListParams, platform: boolean) {
  const scope = auditScope(platform)
  const page = (params.current ?? 1) - 1, size = params.pageSize ?? 10
  if (!Number.isInteger(page) || page < 0 || !Number.isInteger(size) || size < 1 || size > 200 || page * size > 100000) throw new Error('审计分页超出范围')
  const apiParams = cleanParams({ page, size, objectType: params.objectType, action: params.action })
  const res = await request.get(scope.path, { params: apiParams }) as Record<string, unknown>
  if (auditScope(platform).key !== scope.key) throw new Error('审计授权上下文已变化')
  if (!res || !Array.isArray(res.content) || res.content.length > size || typeof res.totalElements !== 'string' || !/^(0|[1-9][0-9]*)$/.test(res.totalElements) || BigInt(res.totalElements) > BigInt(Number.MAX_SAFE_INTEGER) || res.number !== page || res.size !== size) throw new Error('审计分页响应无效')
  return { records: res.content.map(row => auditRecord(row, scope.tenant)), total: Number(res.totalElements) }
}
export async function readSchedulingAudit(id: string, platform: boolean) {
  const scope = auditScope(platform)
  const res = await request.get(`${scope.path}/${auditId(id)}`) as { record: unknown; detail: unknown }
  if (auditScope(platform).key !== scope.key) throw new Error('审计授权上下文已变化')
  if (!res || Object.keys(res).length !== 2 || (res.detail !== null && typeof res.detail !== 'string')) throw new Error('审计详情响应无效')
  const record = auditRecord(res.record, scope.tenant)
  if (record.id !== id || (typeof res.detail === 'string' && res.detail.length > 65536)) throw new Error('审计详情超出范围')
  return { ...record, detail: res.detail as string | null }
}

async function runtimeRead(path:string,options:any,kind:'tasks'|'chains'):Promise<any>{
  const context=schedulingReadContext(kind),result=options===undefined?await request.get(path):await request.get(path,options)
  if(context.key!==schedulingReadContext(kind).key)throw new Error('运行查询身份或授权上下文已变化')
  return result
}
const runtimeIntents=new Map<string,{digest:string;commandId:string}>()
async function runtimePost(path:string,intent:Record<string,unknown>,context:{key:string},kind:'tasks'|'chains'){
  if(context.key!==schedulingReadContext(kind).key)throw new Error('运行命令身份或作用域已变化')
  for(const key of runtimeIntents.keys())if(!key.startsWith(context.key+'|'))runtimeIntents.delete(key)
  const key=context.key+'|'+path,digest=JSON.stringify(intent),prior=runtimeIntents.get(key)
  if(prior && prior.digest!==digest)throw new Error('先前运行命令结果未确认，不能替换命令意图')
  if(!prior && runtimeIntents.size>=64)throw new Error('未确认运行命令过多，请先核对运行状态')
  const commandId=prior?.digest===digest?prior.commandId:crypto.randomUUID()
  runtimeIntents.set(key,{digest,commandId})
  const result=await request.post(path,{commandId,...intent})
  runtimeIntents.delete(key)
  if(context.key!==schedulingReadContext(kind).key)throw new Error('运行结果身份或作用域已变化')
  return result
}

async function currentNodeAttempt(chainId:string|number,run:any,nodeId:string|number){
  const graph=await getChainVersion(chainId,String(run.chainVersionId)),node=graph.nodes.find(n=>String(n.id)===String(nodeId))
  if(!node)throw new Error('图节点与固定运行版本不一致')
  const instances:any[]=await getChainRunNodes(chainId,run.id)
  const candidates=instances.filter(instance=>instance.nodeCode===node.nodeCode)
  candidates.sort((a,b)=>Number(b.attemptNo)-Number(a.attemptNo)||(BigInt(b.id)>BigInt(a.id)?1:-1))
  if(!candidates.length)throw new Error('当前节点尝试不存在')
  return candidates[0]
}
