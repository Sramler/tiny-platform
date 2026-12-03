import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  patch: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    patch: requestMocks.patch,
    post: requestMocks.post,
    put: requestMocks.put,
    delete: requestMocks.delete,
  },
}))

describe('role API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('should request role list with params', async () => {
    requestMocks.get.mockResolvedValue({
      content: [{ id: '1', name: 'Admin', code: 'ROLE_ADMIN' }],
      totalElements: 1,
    })
    const { roleList } = await import('@tiny-platform/access-control-ui/api/role')

    const result = await roleList({ page: 0, size: 10, name: 'Admin' })

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles', {
      params: { page: 0, size: 10, name: 'Admin' },
      timeout: 30_000,
      readTimeoutLocally: true,
    })
    expect(result.content).toHaveLength(1)
    expect(result.content?.[0]?.name).toBe('Admin')
  })

  it('should request role by id', async () => {
    requestMocks.get.mockResolvedValue({ id: '2', name: 'User', code: 'ROLE_USER' })
    const { getRoleById } = await import('@tiny-platform/access-control-ui/api/role')

    const result = await getRoleById('2')

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles/2')
    expect(result.name).toBe('User')
  })

  it('sends definition fields only and never caches authorization responses', async () => {
    const { createRole, updateRole, deleteRole } = await import('@tiny-platform/access-control-ui/api/role')
    const editor = { id: '4', name: 'Editor', code: 'ROLE_EDITOR', enabled: true, builtin: false,
      userIds: [10], permissionIds: [20], recordTenantId: 8 }
    const body = { name: 'Editor', code: 'ROLE_EDITOR', enabled: true, builtin: false,
      description: undefined, riskLevel: undefined, approvalMode: undefined }
    await createRole(editor)
    await updateRole('4', editor)
    await deleteRole('4')
    expect(requestMocks.post).toHaveBeenCalledWith('/sys/roles', body)
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/roles/4', body)
    expect(requestMocks.delete).toHaveBeenCalledWith('/sys/roles/4')
  })

  it('should request all roles', async () => {
    requestMocks.get.mockResolvedValue([{ id: '1', name: 'Admin' }])
    const { getAllRoles } = await import('@tiny-platform/access-control-ui/api/role')

    const result = await getAllRoles()

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles/all')
    expect(result).toHaveLength(1)
  })

  it('reads visible members and sends explicit deltas without response caching', async () => {
    requestMocks.get.mockResolvedValue([])
    const { getRoleMembers, getRoleMemberCandidates, changeRoleMembers } = await import('@tiny-platform/access-control-ui/api/role')
    await getRoleMembers(1)
    await getRoleMemberCandidates(1, 'alice')
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles/1/members')
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles/1/member-candidates', { params: { username: 'alice', limit: 100 } })
    const delta = { addUserIds: [12], removeAssignmentIds: [31] }
    await changeRoleMembers(1, delta)
    expect(requestMocks.patch).toHaveBeenCalledWith('/sys/roles/1/members', delta)
    expect(requestMocks.post).not.toHaveBeenCalled()
  })
  it('does not export retired mixed-carrier resource APIs', async () => {
    const api = await import('@tiny-platform/access-control-ui/api/role')
    expect('getRoleResources' in api).toBe(false)
    expect('updateRoleResources' in api).toBe(false)
  })

  it('reads role permissions and submits the requested delta', async () => {
    requestMocks.get.mockResolvedValue([2001, 2002])
    requestMocks.patch.mockResolvedValueOnce(undefined)
    const { getRolePermissions, changeRolePermissions } = await import('@tiny-platform/access-control-ui/api/role')

    const permissionResult = await getRolePermissions(1)
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/roles/1/permissions')
    expect(permissionResult).toEqual([2001, 2002])

    const payload = { addPermissionIds: [2001, 2002], removePermissionIds: [] }
    await changeRolePermissions(1, payload)
    expect(requestMocks.patch).toHaveBeenCalledWith('/sys/roles/1/permissions', payload)
  })
  it('writes one atomic explicit condition batch retaining string IDs', async () => {
    requestMocks.put.mockResolvedValueOnce({ grants: [], removedPermissionIds: ['2'] })
    const { writeGrantConditions } = await import('@tiny-platform/access-control-ui/api/role')
    const body = { commandId: 'a0000000-0000-0000-0000-000000000001', additions: [{ permissionId: '9007199254740993', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }], removePermissionIds: ['2'] }
    await writeGrantConditions('9', { ...body, subjectId: '7' } as any)
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/roles/9/permission-grants', body, { permissionGrantWriteForbiddenLocally: true })
    expect(() => writeGrantConditions(9007199254740992, body)).toThrow('Invalid grant identity')
  })

})
