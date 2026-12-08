import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: mocks.get,
    post: mocks.post,
    put: mocks.put,
    delete: mocks.delete,
  },
}))

describe('scheduling API', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    const { configureSchedulingUi } = await import('@tiny-platform/scheduling-ui/host')
    configureSchedulingUi({
      request: mocks,
      getCurrentUser: () => ({ id: '8', activeScopeType: 'PLATFORM', activeTenantId: null, activeScopeId: null }),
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

  it('omits empty task and chain filters when opening the execution log', async () => {
    const { listExecutionLogs } = await import('@tiny-platform/scheduling-ui/api')
    mocks.get.mockResolvedValueOnce({ content: [], totalElements: '0' })
    await listExecutionLogs({ taskId: '', chainId: '', page: 0, size: 20 })
    expect(mocks.get).toHaveBeenCalledWith('/scheduling/execution-log', { params: { page: 0, size: 20 } })
    await listExecutionLogs({ taskId: '941', chainId: '', page: 0, size: 20 })
    expect(mocks.get).toHaveBeenLastCalledWith('/scheduling/execution-log', { params: { taskId: '941', page: 0, size: 20 } })
  })

  it('sends precise run-control actions with lossless revisions and no legacy action body', async () => {
    const { submitChainRunControl } = await import('@tiny-platform/scheduling-ui/api')
    const command = { commandId: '80211b79-0db9-4c51-a5f3-36c4a4cfd602', action: 'PAUSE' as const, expectedVersion: '9007199254740993', reason: 'maintenance' }
    await submitChainRunControl(10, 77, command)
    expect(mocks.post).toHaveBeenCalledWith('/platform/scheduling/chain/10/run/77/control/pause', { commandId: command.commandId, expectedVersion: command.expectedVersion, reason: command.reason })
    expect(() => submitChainRunControl(10, 77, { ...command, expectedVersion: 3 as any })).toThrow()
    expect(() => submitChainRunControl(10, 77, { ...command, expectedVersion: '9223372036854775808' })).toThrow()
    expect(() => submitChainRunControl(10, Number.MAX_SAFE_INTEGER + 1, command)).toThrow()
    await submitChainRunControl('9007199254740993', '9007199254740995', command)
    expect(mocks.post).toHaveBeenLastCalledWith('/platform/scheduling/chain/9007199254740993/run/9007199254740995/control/pause', { commandId: command.commandId, expectedVersion: command.expectedVersion, reason: command.reason })
    expect(mocks.post).toHaveBeenCalledTimes(2)
  })

  it('uses platform run-control reads and rejects an explicitly stale tenant scope', async () => {
    const { getChainRunControl, submitChainRunControl } = await import('@tiny-platform/scheduling-ui/api')
    await getChainRunControl('10', '77', 'PLATFORM')
    expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/chain/10/run/77/control')
    expect(() => getChainRunControl('10', '77', 'TENANT')).toThrow('作用域已变化')
    expect(() => submitChainRunControl('10', '77', {commandId:'c',action:'PAUSE',expectedVersion:'0',reason:'reason'}, 'TENANT')).toThrow('作用域已变化')
    expect(mocks.post).not.toHaveBeenCalled()
    const { configureSchedulingUi, useSchedulingHost } = await import('@tiny-platform/scheduling-ui/host')
    configureSchedulingUi({...useSchedulingHost(),getCurrentUser:()=>({id:'8',activeScopeType:'TENANT',activeScopeId:'9',activeTenantId:'9'}),getActiveTenantId:()=> '9'})
    await getChainRunControl('10','77','TENANT')
    expect(mocks.get).toHaveBeenLastCalledWith('/scheduling/chain/10/run/77/control')
    await submitChainRunControl('10','77',{commandId:'c',action:'RESUME',expectedVersion:'0',reason:'reason'},'TENANT')
    expect(mocks.post).toHaveBeenLastCalledWith('/scheduling/chain/10/run/77/control/resume',{commandId:'c',expectedVersion:'0',reason:'reason'})
  })

  it('keeps native Handler command UUID and exact revision across an uncertain response', async () => {
    const { commandExecutionControl } = await import('@tiny-platform/scheduling-ui/api')
    const intent={action:'PAUSE' as const,expectedVersion:'9007199254740993',reason:'maintenance'}
    mocks.post.mockRejectedValueOnce(new Error('connection lost')).mockResolvedValueOnce({version:'9007199254740994'})
    await expect(commandExecutionControl('701',intent)).rejects.toThrow('connection lost')
    const original=mocks.post.mock.calls[0][1]
    await expect(commandExecutionControl('701',{...intent,reason:'different intent'})).rejects.toThrow('不能替换命令意图')
    await commandExecutionControl('701',intent)
    expect(mocks.post).toHaveBeenCalledTimes(2)
    expect(mocks.post.mock.calls[1][1]).toEqual(original)
    expect(original.expectedVersion).toBe('9007199254740993')
    expect(()=>commandExecutionControl('701',{...intent,expectedVersion:2 as any})).toThrow()
  })

  it('releases an unknown control intent only after a verified advanced CAS',async()=>{
    const {commandExecutionControl,getExecutionControl}=await import('@tiny-platform/scheduling-ui/api')
    const intent={action:'PAUSE' as const,expectedVersion:'9007199254740993',reason:'maintenance'}
    mocks.post.mockRejectedValueOnce(new Error('connection lost')).mockResolvedValueOnce({version:'9007199254740995'})
    await expect(commandExecutionControl('702',intent)).rejects.toThrow('connection lost')
    const old=mocks.post.mock.calls[0][1]
    mocks.get.mockResolvedValueOnce({version:intent.expectedVersion})
    await getExecutionControl('702')
    await expect(commandExecutionControl('702',{action:'TERMINATE',expectedVersion:intent.expectedVersion,reason:'cleanup'})).rejects.toThrow('不能替换命令意图')
    mocks.get.mockResolvedValueOnce({version:'9007199254740994'})
    await getExecutionControl('702')
    await commandExecutionControl('702',{action:'TERMINATE',expectedVersion:'9007199254740994',reason:'cleanup'})
    expect(mocks.post.mock.calls[1][1].commandId).not.toBe(old.commandId)
    expect(mocks.post.mock.calls[1][1].expectedVersion).toBe('9007199254740994')
  })

  it('sends only the independent disposition protocol and preserves its uncertain intent',async()=>{
    const {discardExecutionResult,commandExecutionControl}=await import('@tiny-platform/scheduling-ui/api')
    const intent={expectedVersion:'9007199254740993',reason:'isolate original observation',expectedAttempt:'1',expectedExecutionEpoch:'1',expectedReconcileRevision:'742',expectedResultDigest:'a'.repeat(64)}
    mocks.post.mockRejectedValueOnce(new Error('connection lost')).mockResolvedValueOnce({version:'9007199254740994'})
    await expect(discardExecutionResult('916',intent)).rejects.toThrow('connection lost')
    expect(mocks.post).toHaveBeenCalledTimes(1)
    const original=mocks.post.mock.calls[0][1]
    expect(mocks.post.mock.calls[0][0]).toBe('/scheduling/execution-log/916/control')
    expect(original).toEqual({...intent,action:'DISCARD_RESULT',resultDisposition:'DISCARD_AND_ISOLATE',commandId:expect.stringMatching(/^[0-9a-f-]{36}$/)})
    await expect(commandExecutionControl('916',{action:'TERMINATE',expectedVersion:intent.expectedVersion,reason:intent.reason})).rejects.toThrow('不能替换命令意图')
    expect(mocks.post).toHaveBeenCalledTimes(1)
    await discardExecutionResult('916',intent)
    expect(mocks.post).toHaveBeenCalledTimes(2)
    expect(mocks.post.mock.calls[1][1]).toEqual(original)
  })

  it('rejects lossy disposition snapshots and prevents callers substituting a physical selector',async()=>{
    const {discardExecutionResult,commandExecutionControl}=await import('@tiny-platform/scheduling-ui/api')
    const intent={expectedVersion:'0',reason:'explicit isolation',expectedAttempt:'1',expectedExecutionEpoch:'1',expectedReconcileRevision:'742',expectedResultDigest:'a'.repeat(64)}
    for(const key of ['expectedVersion','expectedAttempt','expectedExecutionEpoch','expectedReconcileRevision'])expect(()=>discardExecutionResult('920',{...intent,[key]:1} as any)).toThrow('结果处置快照无效')
    expect(()=>commandExecutionControl('920',{action:'DISCARD_RESULT',expectedVersion:'0',reason:'invalid physical command'} as any)).toThrow('执行控制命令无效')
    expect(mocks.post).not.toHaveBeenCalled()
    mocks.post.mockResolvedValue({version:'1'})
    await discardExecutionResult('920',{...intent,action:'TERMINATE',resultDisposition:'TERMINATE_REMOTE'} as any)
    expect(mocks.post).toHaveBeenCalledWith('/scheduling/execution-log/920/control',{...intent,action:'DISCARD_RESULT',resultDisposition:'DISCARD_AND_ISOLATE',commandId:expect.any(String)})
  })

  it('rejects a private runtime response after active identity changes', async () => {
    const { configureSchedulingUi }=await import('@tiny-platform/scheduling-ui/host')
    const host=await import('@tiny-platform/scheduling-ui/host')
    const current=host.useSchedulingHost(),originalUser=current.getCurrentUser
    let changed=false
    configureSchedulingUi({...current,getCurrentUser:()=>changed?{id:'99',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null}:originalUser()})
    mocks.get.mockImplementation(async()=>{changed=true;return {executionSnapshot:'private body'}})
    const {getChainRun}=await import('@tiny-platform/scheduling-ui/api')
    await expect(getChainRun('10','77')).rejects.toThrow('运行查询身份或授权上下文已变化')
  })

  describe('TaskType', () => {
    it('should request task type list with pagination', async () => {
      mocks.get.mockResolvedValue({ content: [{ id: 1, code: 'billing' }], totalElements: 1 })
      const { taskTypeList } = await import('@tiny-platform/scheduling-ui/api')

      const result = await taskTypeList({ current: 1, pageSize: 10 })

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/task-types', expect.objectContaining({
        params: { page: 0, size: 10 },
      }))
      expect(result.records).toEqual([{ id: 1, code: 'billing' }])
      expect(result.total).toBe(1)
    })

    it('should request single task type detail', async () => {
      mocks.get.mockResolvedValue({ record: { id: 1, code: 'billing', name: 'Billing' } })
      const { getTaskType } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getTaskType(1)

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/task-types/1')
      expect(result).toEqual({ id: 1, code: 'billing', name: 'Billing' })
    })

    it('should request executor identifiers', async () => {
      mocks.get.mockResolvedValue([{ id: 'logging' }, { id: 'shell' }])
      const { getExecutors } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getExecutors()

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/executors')
      expect(result).toEqual(['logging', 'shell'])
    })
  })

  describe('Task', () => {
    it('binds task trigger to the current definition revision', async () => {
      const { triggerTask, listTaskRuns } = await import('@tiny-platform/scheduling-ui/api')
      mocks.get.mockResolvedValue({ record: { id: '1', revision: '9007199254740993' } })
      mocks.post.mockResolvedValue({ id: '91', revision: '0', kind: 'INSTANCE' })
      await triggerTask(1)
      expect(mocks.post).toHaveBeenCalledWith('/scheduling/task/1/trigger', {
        commandId: expect.stringMatching(/^[0-9a-f-]{36}$/), expectedTaskRevision: '9007199254740993',
      })
      await listTaskRuns(1, 2)
      expect(mocks.get).toHaveBeenCalledWith('/scheduling/task/1/runs', { params: { page: 2, size: 10 } })
    })

    it('should request task list with pagination', async () => {
      mocks.get.mockResolvedValue({ content: [{ id: 1, code: 'daily' }], totalElements: 1 })
      const { taskList } = await import('@tiny-platform/scheduling-ui/api')

      const result = await taskList({ current: 1, pageSize: 10 })

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/tasks', expect.objectContaining({
        params: { page: 0, size: 10 },
      }))
      expect(result.records).toEqual([{ id: 1, code: 'daily' }])
    })

    it('should request single task detail', async () => {
      mocks.get.mockResolvedValue({ record: {id: 1, code: 'daily', name: 'Daily Job'} })
      const { getTask } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getTask(1)

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/tasks/1')
      expect(result).toEqual({ id: 1, code: 'daily', name: 'Daily Job',description:undefined,params:undefined,paramSchema:undefined,retryPolicy:undefined })
    })
  })

  describe('CHAIN', () => {
    it('should request CHAIN list with pagination', async () => {
      mocks.get.mockResolvedValue({ content: [{ id: 1, code: 'etl' }], totalElements: 1 })
      const { chainList } = await import('@tiny-platform/scheduling-ui/api')

      const result = await chainList({ current: 1, pageSize: 10 })

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/chains', expect.objectContaining({
        params: { page: 0, size: 10 },
      }))
      expect(result.records).toEqual([{ id: 1, code: 'etl' }])
    })

    it('should request single CHAIN detail', async () => {
      mocks.get.mockResolvedValue({record:{ id: '1', revision:'0', code: 'etl', name: 'ETL Pipeline' },description:'private',chainParams:'{}'})
      const { getChain } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getChain(1)

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/chains/1')
      expect(result).toEqual({ id: '1', revision:'0', code: 'etl', name: 'ETL Pipeline',description:'private',chainParams:'{}' })
    })

    it('should request CHAIN version list', async () => {
      mocks.get.mockResolvedValue({content:[{ id: '1', versionNo: '1' }],totalElements:'1'})
      const { listChainVersions } = await import('@tiny-platform/scheduling-ui/api')

      const result = await listChainVersions(10)

      expect(mocks.get).toHaveBeenCalledWith('/platform/scheduling/chains/10/versions',{params:{page:0,size:200}})
      expect(result).toEqual([{ id: '1', versionNo: '1' }])
    })
  })

  describe('CHAIN trigger and control', () => {
    it('binds graph trigger to its unique published version', async () => {
      mocks.get.mockImplementation((path: string) => Promise.resolve(path.endsWith('/versions')
        ? { content: [{ id: '22', status: 'ACTIVE', activatedAt: '2026-10-08T00:00:00Z', publishedBodyRevision: '9' }], totalElements: '1' }
        : { record: { id: '10', revision: '7' } }))
      mocks.post.mockResolvedValue({ id: '1', revision: '0', kind: 'RUN' })
      const { triggerChain } = await import('@tiny-platform/scheduling-ui/api')
      await triggerChain(10)
      expect(mocks.post).toHaveBeenCalledWith('/scheduling/chain/10/trigger', {
        commandId: expect.any(String), expectedRootRevision: '7', versionId: '22', expectedPublishedBodyRevision: '9',
      })
    })

    it.each(['stopChainRun', 'retryChainRun'] as const)('binds %s to the explicit run revision', async (name) => {
      mocks.get.mockResolvedValue({ id: '77', revision: '9007199254740993' })
      mocks.post.mockResolvedValue({ id: '77', revision: '9007199254740994', kind: 'RUN' })
      const api = await import('@tiny-platform/scheduling-ui/api')
      await api[name](10, 77)
      expect(mocks.post).toHaveBeenCalledWith(`/scheduling/chain/10/run/77/${name === 'stopChainRun' ? 'stop' : 'retry'}`, {
        commandId: expect.any(String), expectedRunRevision: '9007199254740993',
      })
    })

    it('preserves command identity after an uncertain network result', async () => {
      mocks.get.mockResolvedValue({ id: '77', revision: '4' })
      mocks.post.mockRejectedValueOnce(new Error('connection reset')).mockResolvedValueOnce({ id: '77', revision: '5', kind: 'RUN' })
      const { stopChainRun } = await import('@tiny-platform/scheduling-ui/api')
      await expect(stopChainRun(10, 77)).rejects.toThrow('connection reset')
      await stopChainRun(10, 77)
      expect(mocks.post.mock.calls[1]?.[1]).toEqual(mocks.post.mock.calls[0]?.[1])
    })
  })

  describe('CHAIN runs and stats', () => {
    it('should request CHAIN runs with pagination', async () => {
      mocks.get.mockResolvedValue({ content: [{ id: 1, status: 'SUCCESS' }], totalElements: '1' })
      const { getChainRuns } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getChainRuns(10, { current: 1, pageSize: 10 })

      expect(mocks.get).toHaveBeenCalledWith('/scheduling/chain/10/runs', expect.objectContaining({
        params: expect.objectContaining({ page: 0, size: 10 }),
      }))
      expect(result.records).toEqual([{ id: 1, status: 'SUCCESS' }])
      expect(result.total).toBe(1)
    })

    it('should request CHAIN stats', async () => {
      mocks.get.mockResolvedValue({ total: 10, success: 8, failed: 2, avgDurationMs: 1200 })
      const { getChainStats } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getChainStats(10)

      expect(mocks.get).toHaveBeenCalledWith('/scheduling/chain/10/stats')
      expect(result).toEqual({ total: 10, success: 8, failed: 2, avgDurationMs: 1200 })
    })

    it('should request CHAIN run detail', async () => {
      mocks.get.mockResolvedValue({ id: 1, runId: 77, status: 'SUCCESS' })
      const { getChainRun } = await import('@tiny-platform/scheduling-ui/api')

      const result = await getChainRun(10, 77)

      expect(mocks.get).toHaveBeenCalledWith('/scheduling/chain/10/run/77')
      expect(result).toEqual({ id: 1, runId: 77, status: 'SUCCESS' })
    })
  })

  describe('CHAIN node and edge', () => {
    it('binds each node action to the actual instance in the fixed run graph', async () => {
      mocks.get.mockImplementation((path: string) => Promise.resolve(path.endsWith('/versions/22')
        ? { record: { id: '22' }, nodes: [{ id: '11', nodeCode: 'billing' }], edges: [] }
        : path.endsWith('/nodes') ? { content: [{ id: '99', nodeCode: 'billing', attemptNo: 2, commandRevision: '8' }, { id: '88', nodeCode: 'billing', attemptNo: 1, commandRevision: '4' }], totalElements: '2', number: 0, size: 200 }
        : { id: '77', chainVersionId: '22', revision: '9' }))
      mocks.post.mockResolvedValue({ id: '99', revision: '9', kind: 'INSTANCE' })
      const api = await import('@tiny-platform/scheduling-ui/api')
      for (const [name, action] of [['triggerChainRunNode', 'trigger'], ['retryChainRunNode', 'retry'], ['pauseChainRunNode', 'pause'], ['resumeChainRunNode', 'resume']] as const) {
        await api[name](10, 77, 11)
        expect(mocks.post).toHaveBeenLastCalledWith(`/scheduling/chain/10/run/77/node/11/${action}`, {
          commandId: expect.any(String), expectedRunRevision: '9', instanceId: '99', expectedInstanceRevision: '8',
        })
      }
    })
  })
})
