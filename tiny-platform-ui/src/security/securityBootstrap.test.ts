import { describe, it, expect, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ status: vi.fn(), dismissed: vi.fn() }))
vi.mock('@tiny-platform/identity-ui/api/security', () => ({ getSecurityStatus: mocks.status }))
vi.mock('@tiny-platform/identity-ui/api/optionalMfaReminder', () => ({ optionalMfaReminderDismissed: mocks.dismissed }))
import { checkSecurityState } from './securityBootstrap'
describe('MFA mode startup paths', () => {
  it.each([
    [true, false, false, false, false, 'passed'],
    [false, false, false, false, false, 'totp_bind_recommended'],
    [false, false, false, false, true, 'passed'],
    [false, true, false, true, true, 'totp_bind_required'],
    [false, false, true, true, true, 'totp_verify_required'],
  ])('honors mode and never uses reminder dismissal as MFA', async (disableMfa, forceMfa, totpActivated, requireTotp, dismissed, expected) => {
    mocks.status.mockResolvedValue({ disableMfa, forceMfa, totpActivated, totpBound: totpActivated, requireTotp })
    mocks.dismissed.mockReturnValue(dismissed)
    expect((await checkSecurityState()).status).toBe(expected)
  })
})
