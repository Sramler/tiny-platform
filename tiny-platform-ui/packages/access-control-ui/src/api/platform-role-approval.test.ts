import { beforeEach, describe, expect, it, vi } from 'vitest'

const { post, get } = vi.hoisted(() => ({ post: vi.fn(), get: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: { post, get } }))
import {
  approvePlatformRoleAssignmentRequest,
  searchApprovalTargetUsers,
  precheckPlatformRoleAssignmentRequest,
  cancelPlatformRoleAssignmentRequest,
  rejectPlatformRoleAssignmentRequest,
  submitPlatformRoleAssignmentRequest,
} from './platform-role-approval'

beforeEach(() => { post.mockReset(); get.mockReset() })

describe('PBAC domain replay transport', () => {
  it('sends a repeated approval again and propagates current revocation', async () => {
    const denied = new Error('current authorization revoked')
    post.mockResolvedValueOnce({ id: 9, status: 'APPLIED' }).mockRejectedValueOnce(denied)
    await expect(approvePlatformRoleAssignmentRequest(9, 'reviewed')).resolves.toEqual({ id: 9, status: 'APPLIED' })
    await expect(approvePlatformRoleAssignmentRequest(9, 'reviewed')).rejects.toBe(denied)
    expect(post).toHaveBeenCalledTimes(2)
    for (const args of post.mock.calls) {
      expect(args).toEqual(['/platform/role-assignment-requests/9/approve', { comment: 'reviewed' }, { roleApprovalDecisionForbiddenLocally: true }])
    }
  })

  it('prechecks the exact proposal without caching a permission lease', async () => {
    const proposal = { targetUserId: 10, roleIds: [2], actionType: 'GRANT' as const }
    post.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('revoked'))
    await precheckPlatformRoleAssignmentRequest(proposal)
    await expect(precheckPlatformRoleAssignmentRequest(proposal)).rejects.toThrow('revoked')
    expect(post.mock.calls).toEqual([
      ['/platform/role-assignment-requests/precheck', proposal, { roleApprovalPrecheckErrorsLocally: true }],
      ['/platform/role-assignment-requests/precheck', proposal, { roleApprovalPrecheckErrorsLocally: true }],
    ])
  })

  it('preserves the absolute expiry in precheck and submit while approval carries no replacement', async () => {
    const proposal = { targetUserId: 10, roleIds: [2], actionType: 'GRANT' as const, requestedEndTime: '2026-11-10T00:30:00Z' }
    post.mockResolvedValue(undefined)
    await precheckPlatformRoleAssignmentRequest(proposal)
    await submitPlatformRoleAssignmentRequest(proposal)
    await approvePlatformRoleAssignmentRequest(9, 'reviewed')
    expect(post.mock.calls).toEqual([
      ['/platform/role-assignment-requests/precheck', proposal, { roleApprovalPrecheckErrorsLocally: true }],
      ['/platform/role-assignment-requests', proposal, { roleApprovalSubmitForbiddenLocally: true }],
      ['/platform/role-assignment-requests/9/approve', { comment: 'reviewed' }, { roleApprovalDecisionForbiddenLocally: true }],
    ])
  })

  it('does not request legacy response-key caching for any mutation', async () => {
    post.mockResolvedValue(undefined)
    await submitPlatformRoleAssignmentRequest({ targetUserId: 10, roleIds: [2], actionType: 'GRANT', reason: 'needed' })
    await rejectPlatformRoleAssignmentRequest(9)
    await cancelPlatformRoleAssignmentRequest(9)
    expect(post.mock.calls).toEqual([
      ['/platform/role-assignment-requests', { targetUserId: 10, roleIds: [2], actionType: 'GRANT', reason: 'needed' }, { roleApprovalSubmitForbiddenLocally: true }],
      ['/platform/role-assignment-requests/9/reject', { comment: null }],
      ['/platform/role-assignment-requests/9/cancel'],
    ])
  })
})


describe('minimal account reference transport', () => {
  it('uses the controlled reference endpoint with a bounded server projection', async () => {
    const users = [{ userId: 9, username: 'test', displayName: 'Test' }]
    get.mockResolvedValue(users)
    await expect(searchApprovalTargetUsers(' test ')).resolves.toEqual(users)
    expect(get).toHaveBeenCalledWith('/platform/users/reference-options', {
      roleApprovalOptionsErrorsLocally: true,
      params: { keyword: 'test' },
    })
  })
  it('does not enumerate accounts before a search is entered', async () => {
    await expect(searchApprovalTargetUsers('   ')).resolves.toEqual([])
    expect(get).not.toHaveBeenCalled()
  })
})
