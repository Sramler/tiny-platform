import { expect, it, vi } from 'vitest'
const request = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: request }))
import { getRoleNavigationGrants, writeRoleNavigationGrants, writeGrantConditions, getGrantCondition } from './role'
it('handles only navigation write denials in the editor and preserves rejection', async () => {
  const denied = { response: { status: 403 } }
  request.put.mockRejectedValueOnce(denied)
  const command = { commandId: 'intent', expectedRevision: '1', catalogRevision: '2', addKeys: ['UI_ACTION:1'], removeKeys: [] }
  await expect(writeRoleNavigationGrants('1040', command)).rejects.toBe(denied)
  expect(request.put).toHaveBeenCalledWith('/sys/roles/1040/navigation-grants', command, { navigationGrantWriteForbiddenLocally: true })
  await getRoleNavigationGrants('1040')
  expect(request.get).toHaveBeenCalledWith('/sys/roles/1040/navigation-grants')
})

it('keeps business grant rejection local without suppressing detail read authorization', async () => {
  const denied = { response: { status: 403, data: { code: 'PUBLISHED_ALLOW_COVERAGE_REQUIRED' } } }
  request.put.mockRejectedValueOnce(denied)
  const command = { commandId: 'business-intent', additions: [{ permissionId: '20721', expectedRevision: '1', conditionDocument: '{"kind":"constant","value":true}' }], removePermissionIds: [] }
  await expect(writeGrantConditions('1040', command)).rejects.toBe(denied)
  expect(request.put).toHaveBeenLastCalledWith('/sys/roles/1040/permission-grants', command, { permissionGrantWriteForbiddenLocally: true })
  await getGrantCondition('1040', '20721')
  expect(request.get).toHaveBeenLastCalledWith('/sys/roles/1040/permission-grants/20721')
})

it('preserves explicit grant ceiling documents in the atomic command', async () => {
  request.put.mockResolvedValueOnce({ grants: [], removedPermissionIds: [] })
  const command = { commandId: 'ceiling-intent', additions: [{ permissionId: '20721', expectedRevision: '1', conditionDocument: '{"kind":"constant","value":true}', grantLimitsDocument: '{"mode":"BOUNDED","limits":[]}' }], removePermissionIds: [] }
  await writeGrantConditions('1040', command)
  expect(request.put).toHaveBeenLastCalledWith('/sys/roles/1040/permission-grants', command, { permissionGrantWriteForbiddenLocally: true })
})
