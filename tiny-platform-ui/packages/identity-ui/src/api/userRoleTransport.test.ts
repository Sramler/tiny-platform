import { beforeEach, expect, it, vi } from 'vitest'
const http = vi.hoisted(() => ({ get: vi.fn(), patch: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: http }))
import { getUserRoleAssignments, getUserRoleCandidates, changeUserRoles } from './user'
beforeEach(() => vi.clearAllMocks())
it('round trips string read IDs into strict numeric delta IDs without replacing hidden relationships', async () => {
  http.get.mockResolvedValueOnce([{ assignmentId: '4250', roleId: '4184', roleName: 'old' }])
  http.get.mockResolvedValueOnce([{ roleId: '4185', roleName: 'new' }])
  const old = await getUserRoleAssignments(3296), candidates = await getUserRoleCandidates(3296)
  changeUserRoles(3296, { addRoleIds: [candidates[0]!.roleId], removeAssignmentIds: [old[0]!.assignmentId] })
  expect(http.patch).toHaveBeenCalledWith('/sys/users/3296/role-assignments', { addRoleIds: [4185], removeAssignmentIds: [4250] })
})
it('rejects unsafe server IDs before any command and rejects noncanonical command IDs', async () => {
  http.get.mockResolvedValue([{ assignmentId: '9007199254740993', roleId: '4184' }])
  await expect(getUserRoleAssignments(3296)).rejects.toThrow()
  for (const value of [true, null, '01', '1.2', 0, Number.MAX_SAFE_INTEGER + 1])
    expect(() => changeUserRoles(3296, { addRoleIds: [], removeAssignmentIds: [value as number] })).toThrow()
  expect(http.patch).not.toHaveBeenCalled()
})
