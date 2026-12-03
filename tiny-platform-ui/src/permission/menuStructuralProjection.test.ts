import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { MenuDefinition, MenuItem } from '@tiny-platform/access-control-ui/api/menu'
const mocks = vi.hoisted(() => ({ user: { value: null as Record<string, unknown> | null }, fetch: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: mocks.user }) }))
vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({ fetchMenuTreeSnapshot: mocks.fetch }))
const projected = (): MenuItem[] => [{ id: 1, name: 'system', title: '系统', type: 0,
  projectionKind: 'STRUCTURAL_ANCESTOR', component: '', redirect: '', children: [
    { id: 2, name: 'users', title: '用户', type: 1, projectionKind: 'MENU', url: '/system/user' },
  ] }]
// Navigation read marker is not a writable MenuDefinition property.
const writeKeys: keyof MenuDefinition = 'name'
void writeKeys
// @ts-expect-error projectionKind is server-owned and absent from write definitions
const forbiddenWriteKey: keyof MenuDefinition = 'projectionKind'
void forbiddenWriteKey

describe('server structural navigation projection', () => {
  beforeEach(() => { vi.clearAllMocks(); localStorage.clear(); mocks.user.value = {
    userId: 7, activeScopeType: 'TENANT', activeScopeId: 21, activeTenantId: 21, permissionsVersion: 'p1',
  } })
  it('preserves the server-only marker and finite descendants through a verified ETag cache', async () => {
    const menus = projected()
    mocks.fetch.mockResolvedValueOnce({ status: 'ok', menus, etag: '"structural-v3"', permissionsVersion: 'p1', menuConfigVersion: 'm1' })
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    expect((await loadVerifiedMenuTree()).menus).toEqual(menus)
    mocks.fetch.mockResolvedValueOnce({ status: 'not_modified', etag: '"structural-v3"' })
    const result = await loadVerifiedMenuTree()
    expect(result.source).toBe('verified_cache')
    expect(result.menus).toEqual(menus)
    expect(result.menus[0]?.children).toHaveLength(1)
    expect(result.menus[0]?.component).toBe('')
    expect(result.menus[0]?.redirect).toBe('')
  })
  it('replaces the entire structural branch when the server removes the current allowed leaf', async () => {
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    mocks.fetch.mockResolvedValueOnce({ status: 'ok', menus: projected(), etag: '"old"' })
    await loadVerifiedMenuTree()
    mocks.fetch.mockResolvedValueOnce({ status: 'ok', menus: [], etag: '"revoked"' })
    expect((await loadVerifiedMenuTree()).menus).toEqual([])
  })
  it('does not accept a late structural response after an identity or scope change', async () => {
    let resolve!: (value: unknown) => void
    mocks.fetch.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    const { loadVerifiedMenuTree } = await import('./menuTreeLoader')
    const pending = loadVerifiedMenuTree()
    mocks.user.value = { ...mocks.user.value, activeScopeType: 'PLATFORM', activeScopeId: null, activeTenantId: null }
    resolve({ status: 'ok', menus: projected(), etag: '"old-tenant"' })
    await expect(pending).rejects.toThrow('身份或作用域已变化')
    expect(localStorage.length).toBe(0)
  })
})
