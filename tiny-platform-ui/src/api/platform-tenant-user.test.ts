import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    post: requestMocks.post,
  },
}))

describe('platform-tenant-user API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('should request tenant-scoped users through platform bridge API', async () => {
    requestMocks.get.mockResolvedValue({
      content: [{ id: 9, username: 'alice', displayName: 'Alice' }],
      totalElements: 1,
    })
    const { listPlatformTenantUsers } = await import('@tiny-platform/identity-ui/api/platform-tenant-user')

    const result = await listPlatformTenantUsers({
      tenantId: 7,
      current: 2,
      pageSize: 20,
      username: 'alice',
      displayName: 'Ali',
      sorterField: 'displayName',
      sorterOrder: 'descend',
    })

    expect(requestMocks.get).toHaveBeenCalledWith('/platform/tenants/7/users', {
      params: {
        page: 1,
        size: 20,
        username: 'alice',
        displayName: 'Ali',
        sort: 'displayName,desc',
      },
    })
    expect(result.records).toHaveLength(1)
    expect(result.total).toBe(1)
  })

  it('should request tenant-scoped user detail through platform bridge API', async () => {
    requestMocks.get.mockResolvedValue({ id: 9, username: 'alice', displayName: 'Alice' })
    const { getPlatformTenantUserDetail } = await import('@tiny-platform/identity-ui/api/platform-tenant-user')

    await getPlatformTenantUserDetail(7, '9007199254740993')

    expect(requestMocks.get).toHaveBeenCalledWith('/platform/tenants/7/users/9007199254740993')
  })
  it('submits exact platform membership changes and preserves large identifiers', async () => {
    const { joinPlatformTenantMember, removePlatformTenantMember } = await import('@tiny-platform/identity-ui/api/platform-tenant-user')
    expect(() => joinPlatformTenantMember('01', '9')).toThrow()
    expect(() => removePlatformTenantMember('7', '29', '-1')).toThrow()
    expect(requestMocks.post).not.toHaveBeenCalled()
    joinPlatformTenantMember('7', '9007199254740993')
    removePlatformTenantMember('7', '9007199254740994', '2')
    expect(requestMocks.post).toHaveBeenNthCalledWith(1, '/platform/tenants/7/memberships/join', { userId: '9007199254740993' })
    expect(requestMocks.post).toHaveBeenNthCalledWith(2, '/platform/tenants/7/memberships/9007199254740994/remove', { expectedRevision: '2' })
  })

})
