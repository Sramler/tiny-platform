import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ confirm: vi.fn(), info: vi.fn(), message: vi.fn() }))
vi.mock('ant-design-vue', () => ({ Modal: { confirm: mocks.confirm, info: mocks.info }, message: { info: mocks.message } }))
import { useRoleAssignmentReview } from './useRoleAssignmentReview'
const digest = 'a'.repeat(64)
const error = (canConfirm = true) => ({ response: { status: 409, data: { roleAssignmentReview: { digest, canConfirm, entries: [{ targetUserId: 7, roleId: 2, sourceId: 3, action: 'user:read', resourceType: 'user', status: 'CONDITIONAL' }] } } } })
function renderedInfoText() {
  const content = mocks.info.mock.calls[0][0].content
  const dialog = mount({ render: () => content })
  const text = dialog.text()
  dialog.unmount()
  return text
}
describe('role assignment review', () => {
  beforeEach(() => vi.clearAllMocks())
  it('only records confirmation and requires manual submission', async () => {
    const review = useRoleAssignmentReview(), intent = { user: 7, add: [2] }
    expect(review.digestFor(intent)).toBeUndefined(); expect(review.handle(error(), intent)).toBe(true)
    expect(review.digestFor(intent)).toBeUndefined(); await mocks.confirm.mock.calls[0][0].onOk()
    expect(review.digestFor(intent)).toBe(digest); expect(mocks.message).toHaveBeenCalledWith(expect.stringContaining('手动'))
  })
  it('accumulates distinct batch reports without replaying requests', async () => {
    const review = useRoleAssignmentReview(), intent = [7, [2, 3]]
    review.handle(error(), intent); await mocks.confirm.mock.calls[0][0].onOk()
    const second = error(); second.response.data.roleAssignmentReview.digest = 'b'.repeat(64)
    review.handle(second, intent); await mocks.confirm.mock.calls[1][0].onOk()
    review.handle(error(), intent); await mocks.confirm.mock.calls[2][0].onOk()
    expect(review.digestFor(intent)).toBe(`${digest},${'b'.repeat(64)}`)
  })
  it('clears confirmation on target or selection changes', async () => {
    const review = useRoleAssignmentReview(); review.handle(error(), [7, 2]); await mocks.confirm.mock.calls[0][0].onOk()
    expect(review.digestFor([8, 2])).toBeUndefined(); expect(review.digestFor([7, 2])).toBeUndefined()
  })
  it('blocks all-unavailable confirmation', () => {
    const review = useRoleAssignmentReview(); expect(review.handle(error(false), [7])).toBe(true)
    expect(mocks.confirm).not.toHaveBeenCalled(); expect(mocks.info).toHaveBeenCalled(); expect(review.digestFor([7])).toBeUndefined()
  })
  it('ignores stale confirmation after closing', async () => {
    const review = useRoleAssignmentReview(); review.handle(error(), [7]); review.clear(); await mocks.confirm.mock.calls[0][0].onOk(); expect(review.digestFor([7])).toBeUndefined()
  })
  it('distinguishes unregistered operations from unactivated sources', () => {
    const review = useRoleAssignmentReview(), denied = error(false)
    denied.response.data.roleAssignmentReview.entries[0]!.status = 'UNREGISTERED'
    review.handle(denied, [7])
    const label = renderedInfoText()
    expect(label).toContain('业务操作未注册')
    expect(label).not.toContain('来源未激活')
    expect(mocks.confirm).not.toHaveBeenCalled()
    expect(review.digestFor([7])).toBeUndefined()
  })
  it('distinguishes invalid source conditions from absent activation and registration', () => {
    const review = useRoleAssignmentReview(), denied = error(false)
    denied.response.data.roleAssignmentReview.entries[0]!.status = 'INVALID_SOURCE'
    review.handle(denied, [7])
    const label = renderedInfoText()
    expect(label).toContain('来源条件与业务操作不一致')
    expect(label).not.toContain('来源未激活')
    expect(label).not.toContain('业务操作未注册')
    expect(mocks.confirm).not.toHaveBeenCalled()
    expect(review.digestFor([7])).toBeUndefined()
  })
  it('leaves unrelated errors to caller', () => expect(useRoleAssignmentReview().handle({ response: { status: 403 } }, [7])).toBe(false))
})
