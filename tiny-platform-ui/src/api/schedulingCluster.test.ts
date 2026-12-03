import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureSchedulingUi } from '@tiny-platform/scheduling-ui/host'
import { getSchedulingCluster } from '@tiny-platform/scheduling-ui/api'
const get = vi.fn()
let user: Record<string, unknown>
let tenant: string | null
beforeEach(() => {
  get.mockReset(); tenant = null; user = { id: '7', activeScopeType: 'PLATFORM', activeScopeId: null, permissionsVersion: '1', authorities: ['platform:scheduling:cluster:read'] }
  configureSchedulingUi({ request: { get, post: vi.fn(), put: vi.fn(), delete: vi.fn() }, getCurrentUser: () => user, getAuthorities: () => user.authorities as string[], getActiveTenantId: () => tenant, resolveActiveTenantQueryValue: () => tenant, withActiveTenantQuery: q => q, isPlatformRuntimePath: () => false, buildPlatformSchedulingPath: (_, path) => path, buildPlatformSchedulingQuery: q => q, activeScopeChangedEvent: 'active-scope-changed', extractError: (_, fallback) => fallback })
})
describe('platform cluster contract', () => {
  it('calls only the platform endpoint', async () => {
    get.mockResolvedValue({observedAt:'fixture'})
    expect(await getSchedulingCluster()).toEqual({observedAt:'fixture'})
    expect(get).toHaveBeenCalledWith('/platform/scheduling/cluster')
  })
  it.each(['scheduling:*','scheduling:cluster:view','scheduling:audit:list'])('rejects old or unrelated projection %s before transport', async authority => {
    user.authorities = [authority]
    await expect(getSchedulingCluster()).rejects.toThrow()
    expect(get).not.toHaveBeenCalled()
  })
  it('rejects tenant context even when the platform action is present', async () => {
    tenant = '21'
    await expect(getSchedulingCluster()).rejects.toThrow()
    expect(get).not.toHaveBeenCalled()
  })
  it('discards an old authorization version result', async () => {
    let finish!: (v: unknown) => void
    get.mockImplementation(() => new Promise(resolve => {finish = resolve}))
    const pending = getSchedulingCluster()
    user.permissionsVersion = '2'
    finish({observedAt:'obsolete'})
    await expect(pending).rejects.toThrow('上下文已变化')
  })
})
