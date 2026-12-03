import { describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn(), post: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: mocks }))
import {
  requireIdentityContext, requireCredentialView, requireSelfPasswordView, requireTotpView, setupSelfTotp, activateSelfTotp, readUserProfile, writeSelfProfile, changeSelfPassword,
} from '@tiny-platform/identity-ui/api/nativeIdentity'

describe('native identity context boundary', () => {
  const context = { subjectId: '9007199254740993', scopeType: 'TENANT' as const,
    tenantId: '14', permissionsVersion: 'epoch-1' }
  it('rejects stale principal, tenant, or authorization responses', () => {
    for (const changed of [{ subjectId: '2' }, { tenantId: '15' }, { permissionsVersion: 'epoch-2' }]) {
      expect(() => requireIdentityContext({ ...context, ...changed }, context)).toThrow()
    }
    expect(requireIdentityContext(context, context)).toBe(context)
  })
  it('preserves string IDs and rejects malformed target IDs before transport', () => {
    readUserProfile('9007199254740993')
    expect(mocks.get).toHaveBeenCalledWith('/sys/users/9007199254740993/profile')
    expect(() => readUserProfile('01')).toThrow()
    expect(() => readUserProfile('../current')).toThrow()
  })
  it('normalizes omitted platform tenant but rejects missing tenant and stale versions', () => {
    const platform = { ...context, scopeType: 'PLATFORM' as const, tenantId: null }
    const wire = { ...platform, tenantId: undefined } as any
    expect(requireIdentityContext(wire, platform).tenantId).toBeNull()
    expect(() => requireIdentityContext({ ...context, tenantId: undefined } as any, context)).toThrow()
    expect(() => requireIdentityContext({ ...wire, permissionsVersion: 'stale' }, platform)).toThrow()
  })
  it('keeps self profile and original credential commands independent', () => {
    const profile = { commandId: 'profile-command', expectedRevision: '4',
      profile: { displayName: 'Alice', email: '', phone: '' } }
    writeSelfProfile(profile)
    expect(mocks.put).toHaveBeenCalledWith('/self/identity/profile', profile)
    const password = { commandId: 'password-command', expectedCredentialId: '29',
      expectedGeneration: '7', oldPassword: 'original', newPassword: 'replacement',
      confirmAccountChange: true }
    changeSelfPassword(password)
    expect(mocks.post).toHaveBeenCalledWith('/self/identity/password', password)
    expect(mocks.put).not.toHaveBeenCalledWith('/sys/users/current', expect.anything())
  })
  it('accepts only an explicit, self-bound password change capability and valid input limits', () => {
    const view = { ...context, userId: context.subjectId, credentialId: '31', generation: '4', realmKey: 'GLOBAL',
      state: 'ACTIVE' as const, sharedAcrossScopes: true, canChangePassword: false, newPasswordRules: { minLength: 12, maxUtf8Bytes: 72 } }
    expect(requireSelfPasswordView(view).canChangePassword).toBe(false)
    for (const changes of [{ userId: '999' }, { canChangePassword: undefined }, { newPasswordRules: null },
      { newPasswordRules: { minLength: 12, maxUtf8Bytes: 4 } }, { state: 'EXPIRED', canChangePassword: true }]) {
      expect(() => requireSelfPasswordView({ ...view, ...changes } as any)).toThrow()
    }
  })
  it('rejects malformed state or generation without constructing a credential command', () => {
    const view = { ...context, userId: '12', credentialId: '31', generation: '4', realmKey: 'GLOBAL', state: 'ACTIVE' as const, sharedAcrossScopes: true }
    expect(requireCredentialView(view)).toBe(view)
    for (const changed of [{ credentialId: null }, { generation: '0' }, { generation: '01' }, { state: 'ABSENT' }, { sharedAcrossScopes: false }]) {
      expect(() => requireCredentialView({ ...view, ...changed } as any)).toThrow()
    }
    expect(requireCredentialView({ ...view, credentialId: null, generation: '0', state: 'ABSENT' }).state).toBe('ABSENT')
    expect(() => readUserProfile('9223372036854775808')).toThrow()
  })

})

describe('native TOTP private enrollment contract', () => {
  it('normalizes omitted null fields without accepting inconsistent absent states', () => {
    const wire = { credential: { userId: '12', generation: '0', realmKey: 'GLOBAL', state: 'ABSENT', sharedAcrossScopes: true },
      enrollment: { revision: '0', state: 'ABSENT', baseCredentialGeneration: '0' } } as any
    const result = requireTotpView(wire)
    expect(result.credential.credentialId).toBeNull()
    expect(result.enrollment).toMatchObject({ enrollmentId: null, expiresAt: null, baseCredentialId: null })
    expect(() => requireTotpView({ ...wire, enrollment: { ...wire.enrollment, baseCredentialGeneration: '1' } })).toThrow()
  })
  const credential = { userId: '12', credentialId: null, generation: '0', realmKey: 'GLOBAL', state: 'ABSENT' as const, sharedAcrossScopes: true }
  const enrollment = { enrollmentId: '123e4567-e89b-42d3-a456-426614174000', revision: '1', state: 'PENDING' as const,
    expiresAt: '2030-01-01T00:00:00Z', baseCredentialId: null, baseCredentialGeneration: '0' }
  it('rejects corrupt CAS/base/expiry state before commands', () => {
    expect(requireTotpView({ credential, enrollment }).enrollment).toBe(enrollment)
    for (const change of [{ revision: '0' }, { enrollmentId: '../escape' }, { expiresAt: null }, { baseCredentialGeneration: '1' }]) {
      expect(() => requireTotpView({ credential, enrollment: { ...enrollment, ...change } } as any)).toThrow()
    }
  })
  it('requires private otpauth setup response and independent activation path', async () => {
    const body = { commandId: crypto.randomUUID(), expectedCredentialGeneration: '0', expectedEnrollmentId: null, expectedEnrollmentRevision: '0' }
    mocks.post.mockResolvedValueOnce({ view: { credential, enrollment }, otpauthUri: 'https://external.example/secret' })
    await expect(setupSelfTotp(body)).rejects.toThrow('Invalid private TOTP')
    mocks.post.mockResolvedValueOnce({ view: { credential, enrollment }, otpauthUri: 'otpauth://totp/owned?secret=OWNED' })
    await expect(setupSelfTotp(body)).resolves.toHaveProperty('otpauthUri')
    const activate = { commandId: crypto.randomUUID(), expectedEnrollmentRevision: '1', expectedCredentialGeneration: '0', totpCode: '123456' }
    activateSelfTotp(enrollment.enrollmentId, activate)
    expect(mocks.post).toHaveBeenLastCalledWith(`/self/identity/totp/enrollments/${enrollment.enrollmentId}/activate`, activate)
    expect(() => activateSelfTotp('../escape', activate)).toThrow()
  })
})
