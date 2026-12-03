import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'

const mocks = vi.hoisted(() => ({
  user: { value: null as Record<string, unknown> | null },
  fetchMenuTreeSnapshot: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: mocks.user,
  }),
}))

vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({
  fetchMenuTreeSnapshot: mocks.fetchMenuTreeSnapshot,
}))

describe('menuTreeLoader', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    window.localStorage.clear()
    mocks.user = ref<Record<string, unknown> | null>(null)
    mocks.user.value = {
      userId: 7,
      activeTenantId: 9,
      activeScopeType: 'TENANT',
      activeScopeId: 9,
      permissionsVersion: 'perm-v1',
    }
  })

  it('stores a fresh network result with its server ETag', async () => {
    const menus = [{ id: 1, name: 'sys', title: '系统' }]
    mocks.fetchMenuTreeSnapshot.mockResolvedValue({
      status: 'ok',
      menus,
      etag: '"etag-1"',
      menuConfigVersion: 'menu-v1',
      permissionsVersion: 'perm-v1',
    })
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')

    const result = await loadVerifiedMenuTree()

    expect(result).toEqual({ menus, source: 'network', etag: '"etag-1"' })
    expect(mocks.fetchMenuTreeSnapshot).toHaveBeenCalledWith({ ifNoneMatch: undefined })
  })

  it('reuses local menus only after the server returns 304 for the cached ETag', async () => {
    const menus = [{ id: 1, name: 'sys', title: '系统' }]
    mocks.fetchMenuTreeSnapshot.mockResolvedValueOnce({
      status: 'ok',
      menus,
      etag: '"etag-1"',
      menuConfigVersion: 'menu-v1',
      permissionsVersion: 'perm-v1',
    })
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')

    await loadVerifiedMenuTree()
    mocks.fetchMenuTreeSnapshot.mockResolvedValueOnce({
      status: 'not_modified',
      etag: '"etag-1"',
      menuConfigVersion: 'menu-v1',
      permissionsVersion: 'perm-v1',
    })

    const cached = await loadVerifiedMenuTree()

    expect(cached).toEqual({ menus, source: 'verified_cache', etag: '"etag-1"' })
    expect(mocks.fetchMenuTreeSnapshot).toHaveBeenLastCalledWith({ ifNoneMatch: '"etag-1"' })
  })
  it('discards an in-flight response after scope changes without caching it', async () => {
    let resolve!: (value: unknown) => void
    mocks.fetchMenuTreeSnapshot.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    const pending = loadVerifiedMenuTree()
    mocks.user.value = { ...mocks.user.value, activeTenantId: 10, activeScopeId: 10 }
    resolve({ status: 'ok', menus: [{ id: 1, name: 'old' }], etag: '"old"' })
    await expect(pending).rejects.toThrow('身份或作用域已变化')
    expect(window.localStorage.length).toBe(0)
  })

  it('accepts a concurrent identity refresh with the same actor, scope and permissions version', async () => {
    let resolve!: (value: unknown) => void
    mocks.fetchMenuTreeSnapshot.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    const pending = loadVerifiedMenuTree()
    mocks.user.value = { ...mocks.user.value, nickname: '最新展示名' }
    resolve({ status: 'ok', menus: [{ id: 1 }], etag: '"current"' })
    await expect(pending).resolves.toMatchObject({ menus: [{ id: 1 }] })
  })

  it.each(['permissionsVersion', 'userId', 'activeTenantId', 'logout'] as const)(
    'discards a response when %s changes even if the original context returns', async field => {
      const initial = mocks.user.value
      let resolve!: (value: unknown) => void
      mocks.fetchMenuTreeSnapshot.mockImplementationOnce(() => new Promise(done => { resolve = done }))
      const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
      const pending = loadVerifiedMenuTree()
      mocks.user.value = field === 'logout' ? null : { ...initial, [field]: 'different' }
      mocks.user.value = { ...initial }
      resolve({ status: 'ok', menus: [{ id: 1 }], etag: '"late"' })
      await expect(pending).rejects.toThrow('身份或作用域已变化')
      expect(window.localStorage.length).toBe(0)
    },
  )

  it('does not fall back to cached menus after server revocation', async () => {
    mocks.fetchMenuTreeSnapshot.mockResolvedValueOnce({ status: 'ok', menus: [{ id: 1 }], etag: '"old"' })
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    await loadVerifiedMenuTree()
    mocks.fetchMenuTreeSnapshot.mockRejectedValueOnce(new Error('403 revoked'))
    await expect(loadVerifiedMenuTree()).rejects.toThrow('403 revoked')
  })

})
