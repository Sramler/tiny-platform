import request from '@tiny-platform/ui-infrastructure/utils/request'

export type TenantMembership = {
  membershipId: string
  userId: string
  tenantId: string
  status: 'ACTIVE' | 'SUSPENDED' | 'LEFT'
  revision: string
}
export function membershipStatusLabel(status: unknown): string {
  switch (status) {
    case 'ACTIVE': return '有效'
    case 'SUSPENDED': return '已暂停'
    case 'LEFT': return '已退出'
    default: return '未提供'
  }
}

export type MembershipOperation = 'suspend' | 'resume' | 'remove'

function identity(value: string) {
  if (!/^[1-9][0-9]{0,18}$/.test(value) || BigInt(value) > 9223372036854775807n) {
    throw new Error('无效的成员标识')
  }
  return value
}
export type TenantMembershipInvitation = {
  invitationId: string
  tenantId: string
  userId: string
  expiresAt: string
}

export function inviteTenantMembership(userId: string, expiresAt: string) {
  return request.post<TenantMembershipInvitation>('/sys/tenant-memberships/invitations', {
    userId: identity(userId), expiresAt,
  })
}

export function acceptTenantMembershipInvitation(invitationId: string) {
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(invitationId)) {
    throw new Error('无效的邀请编号')
  }
  return request.post<TenantMembership>('/sys/tenant-memberships/invitations/accept', { invitationId })
}

export function joinTenantMembership(userId: string) {
  return request.post<TenantMembership>('/sys/tenant-memberships/join', { userId: identity(userId) })
}

export function readTenantMembership(id: string) {
  return request.get<TenantMembership>(`/sys/tenant-memberships/${identity(id)}`)
}
export function changeTenantMembership(member: TenantMembership, operation: MembershipOperation) {
  if (!['suspend', 'resume', 'remove'].includes(operation)) throw new Error('无效的成员操作')
  if (!/^(0|[1-9][0-9]{0,18})$/.test(member.revision) || BigInt(member.revision) > 9223372036854775807n) {
    throw new Error('请刷新成员信息后重试')
  }
  return request.post<TenantMembership>(`/sys/tenant-memberships/${identity(member.membershipId)}/${operation}`, {
    expectedRevision: member.revision,
  })
}
export function listTenantMemberships(page = 0, size = 20) {
  if (!Number.isInteger(page) || page < 0 || page > 500 || !Number.isInteger(size) || size < 1 || size > 100 || page * size > 10000) throw new Error('无效的成员分页')
  return request.get<{ items: TenantMembership[]; total: number }>('/sys/tenant-memberships', { params: { page, size } })
}

export function changeTenantMemberships(members: TenantMembership[], operation: MembershipOperation) {
  if (!['suspend', 'resume', 'remove'].includes(operation) || members.length < 1 || members.length > 50 || new Set(members.map(member => member.membershipId)).size !== members.length) throw new Error('请选择最多 50 名不同成员')
  const selections = members.map(member => {
    identity(member.membershipId)
    if (!/^(0|[1-9][0-9]{0,18})$/.test(member.revision) || BigInt(member.revision) > 9223372036854775807n) throw new Error('请刷新成员信息后重试')
    return { membershipId: member.membershipId, expectedRevision: member.revision }
  })
  return request.post<TenantMembership[]>(`/sys/tenant-memberships/batch/${operation}`, { members: selections })
}
