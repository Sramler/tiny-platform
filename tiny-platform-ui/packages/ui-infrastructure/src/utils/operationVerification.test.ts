import { describe, expect, it } from 'vitest'
import { isOperationVerificationRequired } from './operationVerification'
describe('recoverable operation verification failure', () => {
  it('accepts only a structured server pre-execution challenge', () => {
    expect(isOperationVerificationRequired({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:identity:password:reset',
    } } })).toBe(true)
  })
  it.each([null, new Error('network'), { response: { status: 401 } }, { response: { status: 403 } },
    { response: { status: 428, data: { code: 'RECENT_TOTP_REQUIRED' } } },
    { response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'bad' } } },
    { response: { status: 429, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:user:create' } } },
  ])('does not retain a command for other errors (%j)', error => expect(isOperationVerificationRequired(error)).toBe(false))
})
