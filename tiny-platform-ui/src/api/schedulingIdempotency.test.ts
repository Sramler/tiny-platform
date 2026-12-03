import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  post: vi.fn(),
  put: vi.fn(),
  get: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    post: mocks.post,
    put: mocks.put,
    get: mocks.get,
    delete: mocks.delete,
  },
}))

describe('scheduling API idempotency', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    const { configureSchedulingUi } = await import('@tiny-platform/scheduling-ui/host')
    configureSchedulingUi({
      request: mocks,
      getCurrentUser: () => ({id:'7',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1'}),
      getAuthorities: () => [],
      getActiveTenantId: () => null,
      resolveActiveTenantQueryValue: (query) => query?.activeTenantId,
      withActiveTenantQuery: (query) => query,
      isPlatformRuntimePath: () => false,
      buildPlatformSchedulingPath: (_currentPath, tenantPath) => tenantPath,
      buildPlatformSchedulingQuery: (query) => query,
      activeScopeChangedEvent: 'active-scope-changed',
      extractError: (_error, fallback) => fallback,
    })
  })

  it('should attach idempotency config for scheduling mutations', async () => {
    const schedulingApi = await import('@tiny-platform/scheduling-ui/api')
    const dto = {commandId:'12345678-1234-1234-1234-123456789abc',definition:{code:'daily-job',name:'Daily Job',description:null,enabled:false,cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW' as const,misfireStrategy:'DO_NOTHING' as const,failureScheduleStrategy:'CONTINUE' as const,chainParams:'{}',parameterStrategy:'MERGE' as const,batchDateOffset:0,executionAuthorityUntil:null}}
    const version = {commandId:dto.commandId,expectedChainRevision:'0',graph:{definition:{editor:'diagram-js' as const,controlFlow:{version:1 as const,start:{x:0,y:0},end:null,edges:[]}},nodes:[],edges:[]}}

    const taskTypeCommand = {commandId:'12345678-1234-1234-1234-123456789abc',code:'type',name:'Type',description:null,executor:'bean',paramSchema:null,defaultTimeoutSec:0,defaultMaxRetry:0,enabled:true}
    await schedulingApi.createTaskType(taskTypeCommand)
    await schedulingApi.updateTaskType(1, {...taskTypeCommand,expectedRevision:'0'})
    await schedulingApi.deleteTaskType(1, {commandId:taskTypeCommand.commandId,expectedRevision:'1'})
    const taskCommand = {commandId:taskTypeCommand.commandId,definition:{code:'task',name:'Task',description:null,executor:'bean',owner:null,params:'{}',paramSchema:null,timeoutSec:0,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT' as const,routeStrategy:'FIRST',enabled:true,scheduleType:'NONE' as const,autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING' as const,executionAuthorityUntil:null}}
    await schedulingApi.createTask(taskCommand)
    await schedulingApi.updateTask(2, {...taskCommand,expectedRevision:'0'})
    await schedulingApi.deleteTask(2, {commandId:taskCommand.commandId,expectedRevision:'1'})
    expect(mocks.post).toHaveBeenCalledWith('/platform/scheduling/tasks',taskCommand)
    expect(mocks.put).toHaveBeenCalledWith('/platform/scheduling/tasks/2',{...taskCommand,expectedRevision:'0'})
    expect(mocks.delete).toHaveBeenCalledWith('/platform/scheduling/tasks/2',{data:{commandId:taskCommand.commandId,expectedRevision:'1'}})
    await schedulingApi.createChain(dto)
    await schedulingApi.updateChain(3, {...dto,expectedRevision:'0'})
    await schedulingApi.deleteChain(3,{commandId:dto.commandId,expectedRevision:'1'})
    await schedulingApi.createChainVersion(3, version)
    await schedulingApi.updateChainVersion(3, 4, {...version,expectedRevision:'0'})
    expect('stopChain' in schedulingApi).toBe(false)
    expect('retryChain' in schedulingApi).toBe(false)
    for(const alias of ['triggerNode','retryNode','pauseNode','resumeNode'])expect(alias in schedulingApi).toBe(false)

    expect(mocks.post).toHaveBeenCalledWith('/platform/scheduling/task-types',taskTypeCommand)
    expect(mocks.put).toHaveBeenCalledWith('/platform/scheduling/task-types/1',{...taskTypeCommand,expectedRevision:'0'})
    expect(mocks.delete).toHaveBeenCalledWith('/platform/scheduling/task-types/1',{data:{commandId:taskTypeCommand.commandId,expectedRevision:'1'}})

  })
})
