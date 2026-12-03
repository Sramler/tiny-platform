import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  patch: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  get: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    patch: mocks.patch,
    post: mocks.post,
    put: mocks.put,
    get: mocks.get,
    delete: mocks.delete,
  },
}))

describe('role/resource/menu API idempotency', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.resetAllMocks()
    mocks.patch.mockResolvedValue(undefined)
  })

  it('keeps PBAC role definitions and permission deltas out of response caching', async () => {
    const { createRole, updateRole, deleteRole, changeRoleMembers, changeRolePermissions } =
      await import('@tiny-platform/access-control-ui/api/role')
    const createData = { name: 'admin', code: 'ADMIN', enabled: true, builtin: false }
    const updateData = { ...createData, name: 'admin-2' }
    const userPayload = { addUserIds: [10, 11], removeAssignmentIds: [] }
    const rolePermissionPayload = { addPermissionIds: [2001, 2002], removePermissionIds: [] }

    await createRole(createData)
    await updateRole('9', updateData)
    await deleteRole('9')
    await changeRoleMembers(9, userPayload)
    await changeRolePermissions(9, rolePermissionPayload)

    const optional = { description: undefined, riskLevel: undefined, approvalMode: undefined }
    expect(mocks.post).toHaveBeenCalledWith('/sys/roles', { ...createData, ...optional })
    expect(mocks.put).toHaveBeenCalledWith('/sys/roles/9', { ...updateData, ...optional })
    expect(mocks.delete).toHaveBeenCalledWith('/sys/roles/9')
    expect(mocks.patch).toHaveBeenCalledWith('/sys/roles/9/members', userPayload)
    expect(mocks.patch).toHaveBeenCalledWith('/sys/roles/9/permissions', rolePermissionPayload)
  })

  const localWriteErrors = { resourceWriteErrorsLocally: true }

  it('executes carrier mutations without cached authorization responses', async () => {
    const { createCarrier, editCarrier, deleteCarrier, deleteCarriers } = await import('@tiny-platform/access-control-ui/api/carrier')
    const definition = { name: 'endpoint', title: 'Endpoint', uri: '/fixture', method: 'GET', enabled: true }
    mocks.post.mockResolvedValue({id:'7'})
    await createCarrier('API_ENDPOINT', definition)
    await editCarrier('API_ENDPOINT', 7, definition)
    await deleteCarrier('API_ENDPOINT', 7)
    await deleteCarriers('UI_ACTION', [7, 8])
    expect(mocks.post).toHaveBeenCalledWith('/sys/api-endpoints', definition, localWriteErrors)
    expect(mocks.put).toHaveBeenCalledWith('/sys/api-endpoints/7', definition, localWriteErrors)
    expect(mocks.delete).toHaveBeenCalledWith('/sys/api-endpoints/7', localWriteErrors)
    expect(mocks.post).toHaveBeenCalledWith('/sys/ui-actions/batch/delete', { ids: [7, 8] })
  })

  it('sends explicit menu commands without cached authorization responses', async () => {
    const { createMenu, updateMenu, deleteMenu, batchDeleteMenus, updateMenuSort, getMenuRequirements, replaceMenuRequirements } = await import('@tiny-platform/access-control-ui/api/menu')
    const definition = { name: 'menu', title: 'Menu', url: '/menu', icon: '', showIcon: true, sort: 0,
      component: '', redirect: '', hidden: false, keepAlive: false, type: 1, parentId: null, enabled: true }
    const command = { definition }
    await createMenu(command)
    await updateMenu(5, command)
    await deleteMenu(5)
    await batchDeleteMenus([5, 6])
    await updateMenuSort(5, 8)
    expect(mocks.post).toHaveBeenCalledWith('/sys/menus', command, localWriteErrors)
    expect(mocks.put).toHaveBeenCalledWith('/sys/menus/5', command, localWriteErrors)
    expect(mocks.delete).toHaveBeenCalledWith('/sys/menus/5', localWriteErrors)
    expect(mocks.post).toHaveBeenCalledWith('/sys/menus/batch/delete', { ids: [5, 6] })
    expect(mocks.put).toHaveBeenCalledWith('/sys/menus/5/sort', { sort: 8 }, localWriteErrors)
    expect(() => batchDeleteMenus(['not-an-id'])).toThrow()
    mocks.get.mockResolvedValue({revision:'3',values:[]})
    await getMenuRequirements(5)
    await replaceMenuRequirements(5, { expectedRevision:'3', values: [] })
    expect(mocks.put).toHaveBeenCalledWith('/sys/menus/5/requirements', { expectedRevision:'3', values: [] }, localWriteErrors)
  })
})
