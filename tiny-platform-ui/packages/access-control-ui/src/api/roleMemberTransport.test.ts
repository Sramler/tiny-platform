import { beforeEach, expect, it, vi } from 'vitest'
const http = vi.hoisted(() => ({ get: vi.fn(), patch: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: http }))
import { getRoleMembers, getRoleMemberCandidates, changeRoleMembers } from './role'
beforeEach(() => vi.clearAllMocks())
it('converts member read IDs to strict command integers for mixed changes', async () => {
  http.get.mockResolvedValueOnce([{ assignmentId: '4250', userId: '3296', username: 'old' }])
  http.get.mockResolvedValueOnce([{ userId: '3297', username: 'new' }])
  const old = await getRoleMembers(4184), candidates = await getRoleMemberCandidates(4184)
  changeRoleMembers(4184, { addUserIds: [candidates[0]!.userId], removeAssignmentIds: [old[0]!.assignmentId] })
  expect(http.patch).toHaveBeenCalledWith('/sys/roles/4184/members', { addUserIds: [3297], removeAssignmentIds: [4250] })
})
it('rejects unsafe member IDs rather than rounding', async () => {
  http.get.mockResolvedValue([{ assignmentId: '9007199254740993', userId: '3296' }])
  await expect(getRoleMembers(4184)).rejects.toThrow()
  expect(() => changeRoleMembers(4184, { addUserIds: [], removeAssignmentIds: [Number.MAX_SAFE_INTEGER + 1] })).toThrow()
  expect(http.patch).not.toHaveBeenCalled()
})
