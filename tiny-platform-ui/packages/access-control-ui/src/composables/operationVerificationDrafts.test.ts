import { expect, it, vi } from 'vitest'
const confirm = vi.hoisted(() => vi.fn())
vi.mock('ant-design-vue', () => ({ Modal: { confirm } }))
import { hasVerificationDraft, registerVerificationDraftGuard } from './operationVerificationDrafts'
import { confirmVerificationDraftLeaveInApp } from './operationVerificationDraftLeave'
it('accepts clean leave without opening a modal', async () => {
  confirm.mockClear()
  expect(hasVerificationDraft()).toBe(false)
  await expect(confirmVerificationDraftLeaveInApp()).resolves.toBe(true)
  expect(confirm).not.toHaveBeenCalled()
})
it('waits for application modal cancel or explicit accept and does not call native confirm', async () => {
  confirm.mockClear()
  const native = vi.spyOn(window, 'confirm')
  const unregister = registerVerificationDraftGuard(() => true)
  try {
    expect(hasVerificationDraft()).toBe(true)
    const cancelled = confirmVerificationDraftLeaveInApp()
    expect(confirm).toHaveBeenCalledOnce()
    confirm.mock.calls[0]![0].onCancel()
    await expect(cancelled).resolves.toBe(false)
    const accepted = confirmVerificationDraftLeaveInApp()
    confirm.mock.calls[1]![0].onOk()
    await expect(accepted).resolves.toBe(true)
    expect(native).not.toHaveBeenCalled()
  } finally { unregister(); native.mockRestore() }
})
