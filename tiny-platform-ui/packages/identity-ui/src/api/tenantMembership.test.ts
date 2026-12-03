import { beforeEach, expect, it, vi } from 'vitest'
const http = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: http }))
import { changeTenantMembership, changeTenantMemberships, joinTenantMembership, readTenantMembership, type TenantMembership } from './tenantMembership'
beforeEach(() => vi.clearAllMocks())
const member: TenantMembership = { membershipId: '9007199254740993', userId: '7', tenantId: '21', status: 'ACTIVE', revision: '9007199254740994' }
it('preserves stable IDs and revision without numeric coercion or global identity fields', () => {
  readTenantMembership(member.membershipId)
  changeTenantMembership(member, 'suspend')
  expect(http.get).toHaveBeenCalledWith('/sys/tenant-memberships/9007199254740993')
  expect(http.post).toHaveBeenCalledWith('/sys/tenant-memberships/9007199254740993/suspend', { expectedRevision: '9007199254740994' })
})
it('rejects malformed IDs and revisions before sending a mutation', () => {
  for (const id of ['0', '01', '../7', '9223372036854775808']) expect(() => readTenantMembership(id)).toThrow()
  for (const revision of ['-1', '01', '1.0', '9223372036854775808']) expect(() => changeTenantMembership({ ...member, revision }, 'resume')).toThrow()
  expect(http.get).not.toHaveBeenCalled()
  expect(http.post).not.toHaveBeenCalled()
})

it('submits a finite explicit batch and rejects duplicate members without partial requests', () => {
  expect(() => changeTenantMemberships([member, member], 'remove')).toThrow()
  expect(http.post).not.toHaveBeenCalled()
  changeTenantMemberships([member, { ...member, membershipId: '8', revision: '2' }], 'remove')
  expect(http.post).toHaveBeenCalledTimes(1)
  expect(http.post).toHaveBeenCalledWith('/sys/tenant-memberships/batch/remove', { members: [{ membershipId: member.membershipId, expectedRevision: member.revision }, { membershipId: '8', expectedRevision: '2' }] })
})

it('joins by exact account ID and lets the authenticated session determine the tenant', () => {
  expect(() => joinTenantMembership('9223372036854775808')).toThrow()
  expect(http.post).not.toHaveBeenCalled()
  joinTenantMembership('9007199254740993')
  expect(http.post).toHaveBeenCalledWith('/sys/tenant-memberships/join', { userId: '9007199254740993' })
})
