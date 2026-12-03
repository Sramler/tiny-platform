import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  patch: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    patch: requestMocks.patch,
  },
}))

describe('permission API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('should request permission options via /sys/permissions/options', async () => {
    requestMocks.get.mockResolvedValue([
      { id: 7001, permissionCode: 'system:resource:list', permissionName: '资源查看' },
    ])
    const { getPermissionOptions } = await import('@tiny-platform/access-control-ui/api/permission')

    const result = await getPermissionOptions('resource', 20)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/permissions/options', {
      params: { keyword: 'resource', limit: 20 },
    })
    expect(result).toHaveLength(1)
    expect(result[0]?.id).toBe(7001)
  })

  it('retains the shared permission list used by resource and role configuration', async () => {
    requestMocks.get.mockResolvedValue([{ id: 1, permissionCode: 'access:role:read', permissionName: '角色读取', enabled: true }])
    const { getPermissionList } = await import('@tiny-platform/access-control-ui/api/permission')
    const rows = await getPermissionList({ keyword: 'role', enabled: true })
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/permissions', { params: { keyword: 'role', enabled: true } })
    expect(rows[0]?.id).toBe(1)
  })
})
