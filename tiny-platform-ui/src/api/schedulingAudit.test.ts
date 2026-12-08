import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureSchedulingUi } from '@tiny-platform/scheduling-ui/host'
import { auditList, readSchedulingAudit } from '@tiny-platform/scheduling-ui/api'
const get = vi.fn()
let user: Record<string, unknown>
let tenant: string | null
const row = { id: '9007199254740993', recordTenantId: '21', objectType: 'chain', objectId: '10', action: 'TRIGGER', performedBy: 'legacy', createdAt: '2026-10-07T00:00:00' }
beforeEach(() => {
  get.mockReset(); tenant = '21'; user = { id: '7', activeScopeType: 'TENANT', activeScopeId: '21', permissionsVersion: '1' }
  configureSchedulingUi({ request: { get, post: vi.fn(), put: vi.fn(), delete: vi.fn() }, getCurrentUser: () => user, getAuthorities: () => [], getActiveTenantId: () => tenant, resolveActiveTenantQueryValue: () => tenant, withActiveTenantQuery: q => q, isPlatformRuntimePath: () => false, buildPlatformSchedulingPath: (_, path) => path, buildPlatformSchedulingQuery: q => q, activeScopeChangedEvent: 'active-scope-changed', extractError: (_, fallback) => fallback })
})
describe('scheduling audit PBAC contract', () => {
  it('uses exact tenant endpoint and preserves large IDs while converting bounded totals', async () => {
    get.mockResolvedValue({ content: [row], totalElements: '1', number: 0, size: 10 })
    expect(await auditList({ current: 1, pageSize: 10, action: 'TRIGGER' }, false)).toEqual({ records: [row], total: 1 })
    expect(get).toHaveBeenCalledWith('/sys/scheduling/audits', { params: { page: 0, size: 10, action: 'TRIGGER' } })
    get.mockResolvedValue({ record: row, detail: '{}' })
    expect((await readSchedulingAudit(row.id, false)).id).toBe(row.id)
    expect(get).toHaveBeenLastCalledWith('/sys/scheduling/audits/9007199254740993')
  })
  it('requires platform-native ownership and does not accept a tenant override', async () => {
    user = { id: '7', activeScopeType: 'PLATFORM', activeScopeId: null }; tenant = null
    const platformRow = { id: row.id, objectType: row.objectType, action: row.action, createdAt: row.createdAt }
    get.mockResolvedValue({ content: [platformRow], totalElements: '1', number: 0, size: 10 })
    expect(await auditList({}, true)).toEqual({ records: [{ ...platformRow, recordTenantId: null, objectId: null, performedBy: null }], total: 1 })
    expect(get).toHaveBeenCalledWith('/platform/scheduling/audits', { params: { page: 0, size: 10 } })
    get.mockResolvedValue({ record: platformRow, detail: null })
    expect(await readSchedulingAudit(row.id, true)).toMatchObject({ ...platformRow, recordTenantId: null, objectId: null, performedBy: null, detail: null })
    get.mockResolvedValue({ content: [row], totalElements: '1', number: 0, size: 10 })
    await expect(auditList({}, true)).rejects.toThrow()
    await expect(auditList({}, false)).rejects.toThrow()
  })
  it.each([{ ...row, id: 9007199254740992 }, { ...row, recordTenantId: '22' }, { ...row, detail: 'internal' }, { ...row, recordTenantId: undefined }, { ...row, action: undefined }])('rejects coerced, foreign or old entity projections', async bad => {
    get.mockResolvedValue({ content: [bad], totalElements: '1', number: 0, size: 10 })
    await expect(auditList({}, false)).rejects.toThrow()
  })
  it('rejects numeric totals, overflowing counts and mismatched detail identity', async () => {
    for (const totalElements of [1, '9007199254740993']) {
      get.mockResolvedValue({ content: [row], totalElements, number: 0, size: 10 })
      await expect(auditList({}, false)).rejects.toThrow()
    }
    get.mockResolvedValue({ record: row, detail: '{}' })
    await expect(readSchedulingAudit('1', false)).rejects.toThrow()
  })
  it('discards responses received after authorization version changes', async () => {
    let finish!: (v: unknown) => void
    get.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const result = auditList({}, false)
    user.permissionsVersion = '2'
    finish({ content: [row], totalElements: '1', number: 0, size: 10 })
    await expect(result).rejects.toThrow('上下文已变化')
  })
})
