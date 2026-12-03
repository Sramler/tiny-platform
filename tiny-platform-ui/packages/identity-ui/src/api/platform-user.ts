import request from '@tiny-platform/ui-infrastructure/utils/request'

export type PlatformUserStatus = 'ACTIVE' | 'DISABLED' | 'REMOVED'

export type PlatformUserListParams = {
  current?: number
  pageSize?: number
  keyword?: string
  enabled?: boolean
  status?: PlatformUserStatus
}

export type PlatformUserListItem = {
  userId: number
  revision: string
  username: string
  nickname?: string
  displayName?: string
  builtin: boolean
  userEnabled?: boolean
  platformStatus: PlatformUserStatus
  hasPlatformRoleAssignment?: boolean
  updatedAt?: string
}

export type PlatformUserDetail = {
  userId: number
  revision: string
  username: string
  nickname?: string
  displayName?: string
  email?: string
  phone?: string
  builtin: boolean
  userEnabled?: boolean
  accountNonExpired?: boolean
  accountNonLocked?: boolean
  credentialsNonExpired?: boolean
  platformStatus: PlatformUserStatus
  hasPlatformRoleAssignment?: boolean
  lastLoginAt?: string
  createdAt?: string
  updatedAt?: string
}

export type PlatformUserRole = {
  roleId: number
  code: string
  name: string
  description?: string
  enabled?: boolean
  builtin?: boolean
}

export type PlatformUserCreatePayload = {
  userId: number
  displayName?: string
  status?: PlatformUserStatus
}

type PageResponse<T> = {
  content?: T[]
  totalElements?: number | string
}

export function listPlatformUsers(params: PlatformUserListParams) {
  return request.get<PageResponse<PlatformUserListItem>>('/platform/users', {
    params: {
      page: (params.current || 1) - 1,
      size: params.pageSize || 10,
      keyword: params.keyword,
      enabled: params.enabled,
      status: params.status,
    },
  }).then((res) => ({
    records: res.content || [],
    total: Number(res.totalElements ?? 0),
  }))
}

export function getPlatformUserDetail(userId: number | string) {
  return request.get<PlatformUserDetail>(`/platform/users/${userId}`)
}

export function createPlatformUser(payload: PlatformUserCreatePayload) {
  return request.post<void>('/platform/users', payload)
}

export function updatePlatformUserStatus(userId: number | string, status: PlatformUserStatus) {
  return request.patch<void>(`/platform/users/${userId}/status`, { status })
}

export function getPlatformUserRoles(userId: number | string) {
  return request.get<PlatformUserRole[]>(`/platform/users/${userId}/roles`)
}

export interface PlatformRoleDelta {
  activationReviewDigest?: string
  addRoleIds: number[]
  removeRoleIds: number[]
}

export function precheckPlatformUserRoleChange(userId: number | string, delta: PlatformRoleDelta) {
  return request.post<void>(`/platform/users/${userId}/roles/precheck`, delta)
}

export function changePlatformUserRoles(userId: number | string, delta: PlatformRoleDelta) {
  return request.patch<void>(`/platform/users/${userId}/roles`, delta)
}

export type PlatformUserDeleteTarget = { userId: number; expectedRevision: string }

/** Remove platform eligibility only. The unified account and tenant memberships are retained. */
export function batchDeletePlatformUsers(payload: { commandId: string; targets: PlatformUserDeleteTarget[] }) {
  return request.post<void>('/platform/users/batch-delete', payload)
}
