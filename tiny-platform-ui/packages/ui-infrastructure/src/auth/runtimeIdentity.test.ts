import { describe, expect, it } from 'vitest'
import { normalizeIdentityProjection, runtimeAuthorities } from './runtimeIdentity'

describe('Session authorization and authentication fields', () => {
  it('reads business authorities and verified factors independently', () => {
    const actor = normalizeIdentityProjection({
      authorities: ['system:user:list'], authenticationMethods: ['password', 'totp'], roles: ['SELF_ACCOUNT'],
    })
    expect(runtimeAuthorities(actor)).toEqual(['system:user:list'])
    expect(actor.authenticationMethods).toEqual(['password', 'totp'])
    expect(actor.roles).toEqual(['SELF_ACCOUNT'])
  })

  it('does not infer actions from factors or roles', () => {
    expect(runtimeAuthorities(normalizeIdentityProjection({
      authorities: [], authenticationMethods: ['password'], roles: ['ROLE_SUPER_ADMIN'],
    }))).toEqual([])
  })

  it('reads legacy role codes only when roles is absent', () => {
    const legacy = normalizeIdentityProjection({ roleCodes: ['SELF_ACCOUNT'] })
    expect(legacy.roles).toEqual(['SELF_ACCOUNT'])
    expect(legacy).not.toHaveProperty('roleCodes')
    expect(normalizeIdentityProjection({ roles: ['reviewer'], roleCodes: ['admin'] }).roles)
      .toEqual(['reviewer'])
  })

  it('keeps empty or malformed roles from restoring any old role codes', () => {
    for (const roles of [[], null, undefined, 'admin', [42], ['reviewer', ' '], { name: 'admin' },
      ['reviewer', ' owner'], ['owner\u00a0'], ['reviewer', 'ro\nle'], ['ro\u0085le'], ['管'.repeat(51)]]) {
      expect(normalizeIdentityProjection({ roles, roleCodes: ['admin'] }).roles).toEqual([])
    }
  })

  it('preserves stored role spelling and counts Unicode code points to the database limit', () => {
    const maxRole = '𠮷'.repeat(50)
    const codes = [maxRole, 'review team', 'ROLE_ADMIN', 'review team']
    expect(normalizeIdentityProjection({ roles: codes }).roles).toEqual(['ROLE_ADMIN', 'review team', maxRole])
    expect(normalizeIdentityProjection({ roleCodes: ['reviewer', maxRole + 'a'] }).roles).toEqual([])
  })

  it('uses only explicit legacy business permissions during a rolling upgrade', () => {
    const actor = normalizeIdentityProjection({
      authorities: ['system:user:delete', 'FACTOR_PASSWORD'],
      permissions: ['system:user:list', 'SCOPE_openid'],
    })
    expect(runtimeAuthorities(actor)).toEqual(['system:user:list'])
    expect(actor.authenticationMethods).toEqual([])
    expect(actor).not.toHaveProperty('permissions')
  })

  it('never restores old mixed authorities on missing, empty or malformed permission projections', () => {
    for (const permissions of [undefined, [], 'system:user:delete']) {
      expect(runtimeAuthorities(normalizeIdentityProjection({
        permissions, authorities: ['system:user:delete', 'FACTOR_PASSWORD'],
      }))).toEqual([])
    }
    expect(runtimeAuthorities(normalizeIdentityProjection({
      authorities: ['system:user:delete'], permissions: ['system:user:list'], authenticationMethods: null,
    }))).toEqual([])
  })
})
