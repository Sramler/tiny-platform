import type { TenantMembership } from './tenantMembership'
import type { ScopedUserSummary } from './user'
import { scopedUserListParams, type UserListParams } from './scopedUserList'
import request from '@tiny-platform/ui-infrastructure/utils/request'

export type PlatformTenantUserListParams = UserListParams & { tenantId: number }
export type PlatformTenantUserListItem = ScopedUserSummary & {
  membershipStatus: TenantMembership['status']
  membershipRevision: string
}

export type PlatformTenantUserDetail = PlatformTenantUserListItem

type PageResponse<T> = {
  content?: T[]
  totalElements?: number
}

export function listPlatformTenantUsers(params: PlatformTenantUserListParams) {
  return request.get<PageResponse<PlatformTenantUserListItem>>(`/platform/tenants/${params.tenantId}/users`, {
    params: scopedUserListParams(params),
  }).then((res) => ({
    records: res.content || [],
    total: res.totalElements || 0,
  }))
}

export function getPlatformTenantUserDetail(tenantId: number | string, userId: number | string) {
  return request.get<PlatformTenantUserDetail>(`/platform/tenants/${exactId(String(tenantId))}/users/${exactId(String(userId))}`)
}

export function joinPlatformTenantMember(tenantId: string, userId: string) {
  return request.post<TenantMembership>(`/platform/tenants/${exactId(tenantId)}/memberships/join`, { userId: exactId(userId) })
}

export function removePlatformTenantMember(tenantId: string, membershipId: string, expectedRevision: string) {
  if (!/^(0|[1-9][0-9]{0,18})$/.test(expectedRevision) || BigInt(expectedRevision) > 9223372036854775807n) {
    throw new Error('请刷新成员信息后重试')
  }
  return request.post<TenantMembership>(`/platform/tenants/${exactId(tenantId)}/memberships/${exactId(membershipId)}/remove`, { expectedRevision })
}

function exactId(id: string) {
  if (!/^[1-9][0-9]{0,18}$/.test(id) || BigInt(id) > 9223372036854775807n) throw new Error('无效的账号或租户标识')
  return id
}
