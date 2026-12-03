// user.ts 用户相关 API 封装
import request from '@tiny-platform/ui-infrastructure/utils/request'
import { syncTenantContextFromClaims } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { normalizeIdentityProjection } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
// axios 已在 request.ts 中引入，此处不再需要
// import axios from 'axios'

import { scopedUserListParams, type UserListParams } from './scopedUserList'
export type { UserListParams } from './scopedUserList'

export type UserSummary = {
  id: string
  username: string
  userCode?: string
  /**
   * 当前活动租户主字段。
   * 页面与运行时上下文应优先消费该字段。
   */
  activeTenantId?: number
  nickname?: string
  email?: string
  phone?: string
  activeScopeType?: ActiveScopeType
  activeScopeId?: number
  hasAvatar?: boolean
  enabled?: boolean
  accountNonExpired?: boolean
  accountNonLocked?: boolean
  credentialsNonExpired?: boolean
  failedLoginCount?: number
  lastLoginAt?: string
  lastFailedLoginAt?: string
  temporarilyLocked?: boolean
  lockRemainingMinutes?: number
}

export type ScopedUserSummary = {
  id: string
  userCode: string
  username: string
  displayName: string | null
  membershipId: string
  membershipStatus: string
  effectiveActive: boolean
}

export type UserRoleAssignment = { assignmentId: number; roleId: number; roleName: string; status: string; startsAt?: string; endsAt?: string }
export type UserRoleCandidate = { roleId: number; roleName: string }
export type UserRoleDelta = { addRoleIds: number[]; removeAssignmentIds: number[]; activationReviewDigest?: string }

type PageResponse<T> = {
  content?: T[]
  totalElements?: number
}

export function userList(params: UserListParams) {
  return request.get<PageResponse<ScopedUserSummary>>('/sys/users', { params: scopedUserListParams(params) }).then((res) => {
    // request 拦截器已自动解析 data，所以 res 直接就是响应体
    return {
      // records 是表格的数据源
      records: res.content || [],
      // total 是数据总数，用于分页
      total: res.totalElements || 0,
    }
  })
}

// 获取用户详情
export function getUserById(id: string) {
  return request.get<ScopedUserSummary>(`/sys/users/${id}`)
}

export function getCurrentUser() {
  return request.get<UserSummary>('/sys/users/current').then((response) => {
    const user = normalizeIdentityProjection(response)
    syncTenantContextFromClaims(user)
    return user
  })
}

export type ActiveScopeType = 'PLATFORM' | 'TENANT'

export type ActiveScopeSwitchPayload = {
  scopeType: ActiveScopeType
  /**
   * `TENANT` 下可显式携带目标 tenantId，供平台态切回租户态使用；
   * `ORG/DEPT` 下表示目标组织单元 id。
   */
  scopeId: string | null
}

/**
 * `POST /sys/users/current/active-scope` 成功响应体（与后端 UserController 对齐）。
 * Web 调用方切换后重新读取 Session principal 与用户信息，重建当前作用域运行态。
 */
export type ActiveScopeSwitchResult = {
  success?: boolean
  newActiveScopeType?: ActiveScopeType
  newActiveScopeId?: string | null
  activeTenantId?: string | null
  activeScopeType?: ActiveScopeType
  activeScopeId?: string | null
  bearerAuthorizationRequired?: boolean
}

/**
 * 切换当前会话 active scope。仅返回 POST 响应体，不隐式拉取 `/sys/users/current`。
 */
export function switchActiveScope(payload: ActiveScopeSwitchPayload) {
  if (!(payload.scopeType === 'PLATFORM' && payload.scopeId === null
    || payload.scopeType === 'TENANT' && typeof payload.scopeId === 'string' && /^[1-9]\d*$/.test(payload.scopeId))) {
    throw new Error('Exact native target scope required')
  }
  return request.post<ActiveScopeSwitchResult>('/sys/users/current/active-scope', payload)
}

// 检查用户名是否存在（后端需要实现用户名检查接口）
export function checkUsernameExists(username: string) {
  // 暂时使用用户列表接口来检查用户名是否存在
  return userList({ username, current: 1, pageSize: 1 }).then((res) => {
    const exists = res.records && res.records.length > 0
    return { exists, message: exists ? '用户名已存在' : '用户名可用' }
  })
}

// Read DTOs encode BIGINT as text; strict delta commands require safe JSON integers.
function relationshipId(value: unknown): number {
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^[1-9]\d*$/.test(value))) throw new Error('无效角色关系标识')
  const id = Number(value)
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('角色关系标识超出安全范围')
  return id
}

// 获取指定用户已绑定的角色ID列表
export function getUserRoleAssignments(userId: number): Promise<UserRoleAssignment[]> {
  return request.get<UserRoleAssignment[]>(`/sys/users/${relationshipId(userId)}/role-assignments`).then(rows => rows.map(row => ({ ...row, assignmentId: relationshipId(row.assignmentId), roleId: relationshipId(row.roleId) })))
}
export function getUserRoleCandidates(userId: number, roleCode?: string): Promise<UserRoleCandidate[]> {
  return request.get<UserRoleCandidate[]>(`/sys/users/${relationshipId(userId)}/role-candidates`, { params: { roleCode, limit: 100 } }).then(rows => rows.map(row => ({ ...row, roleId: relationshipId(row.roleId) })))
}
export function changeUserRoles(userId: number, delta: UserRoleDelta) {
  return request.patch(`/sys/users/${relationshipId(userId)}/role-assignments`, { ...delta, addRoleIds: delta.addRoleIds.map(relationshipId), removeAssignmentIds: delta.removeAssignmentIds.map(relationshipId) })
}
