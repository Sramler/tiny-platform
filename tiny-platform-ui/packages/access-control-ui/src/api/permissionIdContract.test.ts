import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: api }))
import { getPermissionList, getPermissionOptions } from './permission'
import { getRolePermissions } from './role'
beforeEach(() => { vi.clearAllMocks() })
it('normalizes permission catalogue, options and initial role selection to the same safe ID namespace', async () => {
  api.get.mockResolvedValueOnce([{ id: '21741', permissionCode: 'platform:user:create', enabled: true }, { id: 20310, permissionCode: 'platform:user:edit', enabled: true }])
  const catalogue = await getPermissionList()
  api.get.mockResolvedValueOnce([{ id: '21741', permissionCode: 'platform:user:create', permissionName: '新增平台用户' }])
  expect((await getPermissionOptions())[0]?.id).toBe(21741)
  api.get.mockResolvedValueOnce(['21741', 20310])
  const initial = new Set(await getRolePermissions(1040))
  expect(catalogue.filter(row => initial.has(row.id)).map(row => row.id)).toEqual([21741, 20310])
  const after = new Set([20310])
  expect([...initial].filter(id => !after.has(id))).toEqual([21741])
  expect([...after].filter(id => !initial.has(id))).toEqual([])
})
it.each(['9007199254740993', '1e3', '1.5', 9007199254740992])('rejects unsafe permission identifiers %s instead of silently changing selection', async id => {
  api.get.mockResolvedValueOnce([{ id }]); await expect(getPermissionList()).rejects.toThrow()
  api.get.mockResolvedValueOnce([{ id }]); await expect(getPermissionOptions()).rejects.toThrow()
  api.get.mockResolvedValueOnce([id]); await expect(getRolePermissions(1040)).rejects.toThrow()
})
