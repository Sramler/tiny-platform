import { describe, it, expect } from 'vitest'
import { normalizeRecoveryRedirect } from './routePolicy'
describe('recovery redirect', () => {
  it('preserves business query and fragment', () => {
    expect(normalizeRecoveryRedirect('/system/role?q=a#row')).toBe('/system/role?q=a#row')
  })
  it.each(['/exception/503?redirect=/x', '/bootstrap?redirect=/x', '/login', '/self/security/totp-verify', '//evil.example', 'https://evil.example'])('rejects cyclic or external target %s', target => {
    expect(normalizeRecoveryRedirect(target)).toBe('/')
  })
})
