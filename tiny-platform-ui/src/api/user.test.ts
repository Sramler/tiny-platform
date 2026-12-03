import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  post: vi.fn(),
  put: vi.fn(),
  patch: vi.fn(),
  get: vi.fn(),
  delete: vi.fn(),
  syncTenantContextFromClaims: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    post: mocks.post,
    put: mocks.put,
    patch: mocks.patch,
    get: mocks.get,
    delete: mocks.delete,
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  syncTenantContextFromClaims: mocks.syncTenantContextFromClaims,
}))

describe('user.ts', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.clearAllMocks()
  })

  it('exposes no combined global identity or password write API', async () => {
    const api = await import('@tiny-platform/identity-ui/api/user')
    for (const name of ['createUser', 'updateUser', 'resetUserPassword']) expect(name in api).toBe(false)
  })

  it('uses explicit role deltas and exposes no retired global lifecycle mutations', async () => {
    const api = await import('@tiny-platform/identity-ui/api/user')
    for (const name of ['deleteUser', 'batchDeleteUsers', 'batchEnableUsers', 'batchDisableUsers']) {
      expect(name in api).toBe(false)
    }
    const payload = { addRoleIds: [3, 4], removeAssignmentIds: [8] }
    await api.changeUserRoles(9, payload)
    expect(mocks.patch).toHaveBeenCalledWith('/sys/users/9/role-assignments', payload)
    expect(mocks.post).not.toHaveBeenCalled()
    expect(mocks.delete).not.toHaveBeenCalled()
  })

  it('reads explicit assignment records without client scope overrides', async () => {
    const rows = [{ assignmentId: 8, roleId: 3, roleName: 'Role' }]
    mocks.get.mockResolvedValue(rows)
    const { getUserRoleAssignments } = await import('@tiny-platform/identity-ui/api/user')
    expect(await getUserRoleAssignments(9)).toEqual(rows)
    expect(mocks.get).toHaveBeenCalledWith('/sys/users/9/role-assignments')
  })

  it('should request current user and sync active tenant context', async () => {
    const payload = { id: '7', username: 'alice', activeTenantId: 9 }
    mocks.get.mockResolvedValue(payload)

    const { getCurrentUser } = await import('@tiny-platform/identity-ui/api/user')
    const result = await getCurrentUser()

    expect(mocks.get).toHaveBeenCalledWith('/sys/users/current')
    expect(result).toEqual({ ...payload, authorities: [], roles: [], authenticationMethods: [] })
    expect(mocks.syncTenantContextFromClaims).toHaveBeenCalledWith(result)
  })

  it('should switch active scope and return POST body without implicit getCurrentUser', async () => {
    const postBody = {
      success: true,
      tokenRefreshRequired: true,
      newActiveScopeType: 'DEPT' as const,
      newActiveScopeId: 200,
      activeTenantId: 9,
    }
    mocks.post.mockResolvedValue(postBody)

    const { switchActiveScope } = await import('@tiny-platform/identity-ui/api/user')
    const result = await switchActiveScope({ scopeType: 'TENANT', scopeId: '200' })

    expect(mocks.post).toHaveBeenCalledWith('/sys/users/current/active-scope', { scopeType: 'TENANT', scopeId: '200' })
    expect(mocks.get).not.toHaveBeenCalled()
    expect(result.success).toBe(true)
    expect(result.newActiveScopeId).toBe(200)
  })

  it('should allow PLATFORM and explicit TENANT payloads for active scope switch', async () => {
    mocks.post.mockResolvedValue({ success: true, activeScopeType: 'PLATFORM' })

    const { switchActiveScope } = await import('@tiny-platform/identity-ui/api/user')

    await switchActiveScope({ scopeType: 'PLATFORM', scopeId: null })
    await switchActiveScope({ scopeType: 'TENANT', scopeId: '9' })

    expect(mocks.post).toHaveBeenNthCalledWith(1, '/sys/users/current/active-scope', { scopeType: 'PLATFORM', scopeId: null })
    expect(mocks.post).toHaveBeenNthCalledWith(2, '/sys/users/current/active-scope', {
      scopeType: 'TENANT',
      scopeId: '9',
    })
  })
})
