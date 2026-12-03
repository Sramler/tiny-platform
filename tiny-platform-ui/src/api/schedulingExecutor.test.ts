import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureSchedulingUi } from '@tiny-platform/scheduling-ui/host'
import { getExecutors, taskTypeList, getTaskType } from '@tiny-platform/scheduling-ui/api'
const get = vi.fn()
let user: Record<string, unknown>
let tenant: string | null
const descriptor = { id: 'handler', mode: 'BEAN', resultMode: 'SYNC', queryable: false, cancellable: false }
beforeEach(() => {
  get.mockReset(); tenant = null; user = { id: '7', activeScopeType: 'PLATFORM', activeScopeId: null, activeTenantId: null, permissionsVersion: '1', authorities: [] }
  configureSchedulingUi({ request: { get, post: vi.fn(), put: vi.fn(), delete: vi.fn() }, getCurrentUser: () => user, getAuthorities: () => user.authorities as string[], getActiveTenantId: () => tenant, resolveActiveTenantQueryValue: () => tenant, withActiveTenantQuery: q => q, isPlatformRuntimePath: () => false, buildPlatformSchedulingPath: (_, path) => path, buildPlatformSchedulingQuery: q => q, activeScopeChangedEvent: 'active-scope-changed', extractError: (_, fallback) => fallback })
})
describe('executor catalogue contract', () => {
  it('uses the platform catalogue and derives identifiers from policy-filtered descriptors', async () => {
    get.mockResolvedValue([descriptor])
    expect(await getExecutors()).toEqual(['handler'])
    expect(get).toHaveBeenCalledWith('/platform/scheduling/executors')
    expect(await getExecutors(true)).toEqual([descriptor])
  })
  it('uses only the exact tenant catalogue', async () => {
    tenant = '21'; user = { ...user, activeScopeType: 'TENANT', activeTenantId: '21', activeScopeId: '21' }
    get.mockResolvedValue([descriptor])
    await getExecutors(true)
    expect(get).toHaveBeenCalledWith('/sys/scheduling/executors')
  })
  it.each(['activeScopeId', 'activeTenantId'])('rejects a mixed platform %s', async key => {
    user[key] = '21'
    await expect(getExecutors()).rejects.toThrow()
    expect(get).not.toHaveBeenCalled()
  })
  it.each(['permissionsVersion', 'id', 'authorities'])('discards a late catalogue after %s changes', async key => {
    let finish!: (value: unknown) => void
    get.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const pending = getExecutors()
    user[key] = key === 'authorities' ? ['changed:projection:read'] : '2'
    finish([descriptor])
    await expect(pending).rejects.toThrow('上下文已变化')
  })
})

describe('task type queries', () => {
  it('uses native platform list and exact string detail IDs', async () => {
    get.mockResolvedValueOnce({content:[],totalElements:'0'}).mockResolvedValueOnce({record:{id:'9007199254740993'},description:'private',paramSchema:'{}'})
    await taskTypeList({current:1,pageSize:10})
    expect(get).toHaveBeenCalledWith('/platform/scheduling/task-types', {params:{page:0,size:10}})
    expect(await getTaskType('9007199254740993')).toEqual({id:'9007199254740993',description:'private',paramSchema:'{}'})
    expect(get).toHaveBeenLastCalledWith('/platform/scheduling/task-types/9007199254740993')
  })
  it('rejects unsafe identifiers before request', async () => {
    for (const id of [Number.MAX_SAFE_INTEGER+1,'01','9223372036854775808','1/2']) await expect(getTaskType(id)).rejects.toThrow()
    expect(get).not.toHaveBeenCalled()
  })
  it('drops a detail after same-version authority revocation', async () => {
    let finish!: (value: unknown) => void
    get.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const pending = getTaskType('1')
    user.authorities = ['changed:projection:read']
    finish({record:{id:'1'},description:'private'})
    await expect(pending).rejects.toThrow('上下文已变化')
  })
  it('drops a list after tenant context change', async () => {
    let finish!: (value: unknown) => void
    get.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const pending = taskTypeList({current:1,pageSize:10})
    tenant='21'
    finish({content:[],totalElements:0})
    await expect(pending).rejects.toThrow()
  })
})
