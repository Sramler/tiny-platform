import request from '@tiny-platform/ui-infrastructure/utils/request'

export type RoleApprovalId = string | number

export type PlatformRoleAssignmentRequestItem = {
  id: RoleApprovalId
  targetUserId: RoleApprovalId
  targetUsername?: string | null
  targetDisplayName?: string | null
  roleId: RoleApprovalId
  roleCode?: string | null
  roleName?: string | null
  actionType: string
  status: string
  requestedBy: number
  /** Absolute ISO timestamp; null means no requested expiry. */
  requestedEndTime?: string | null
  targetAssignmentId?: string | null
  targetAssignmentRevision?: string | null
  requestedAt?: string
  reviewedBy?: number | null
  reviewedAt?: string | null
  reason?: string | null
  reviewComment?: string | null
  appliedAt?: string | null
  applyError?: string | null
  /** Display projection only; every mutation is authorized again by the server. */
  allowedActions: ('approve' | 'reject' | 'cancel')[]
}

type PageResponse<T> = {
  content?: T[]
  totalElements?: number
  totalPages?: number
  pageNumber?: number
  pageSize?: number
}

export type ListPlatformRoleAssignmentRequestsParams = {
  targetUserId?: RoleApprovalId
  status?: string
  current?: number
  pageSize?: number
}

export async function listPlatformRoleAssignmentRequests(params: ListPlatformRoleAssignmentRequestsParams) {
  const current = params.current ?? 1
  const pageSize = params.pageSize ?? 20
  const res = await request.get<PageResponse<PlatformRoleAssignmentRequestItem>>('/platform/role-assignment-requests', {
    roleApprovalQueueForbiddenLocally: true,
    params: {
      page: current - 1,
      size: pageSize,
      targetUserId: params.targetUserId,
      status: params.status,
    },
  })
  return {
    records: res.content ?? [],
    total: res.totalElements ?? 0,
    pageSize: res.pageSize ?? pageSize,
    pageNumber: res.pageNumber ?? current - 1,
  }
}

export function getPlatformRoleAssignmentRequest(id: RoleApprovalId) {
  return request.get<PlatformRoleAssignmentRequestItem>(`/platform/role-assignment-requests/${id}`)
}

export type AssignmentTarget = { roleId: RoleApprovalId; assignmentId: string; expectedRevision: string }
export type SubmitPlatformRoleAssignmentRequestPayload = {
  /** Required for REVOKE: one exact, generation-bound source for each roleId; omitted for GRANT. */
  assignmentTargets?: AssignmentTarget[]
  activationReviewDigest?: string
  targetUserId: RoleApprovalId
  roleIds: RoleApprovalId[]
  actionType: 'GRANT' | 'REVOKE'
  /** GRANT only, absolute ISO timestamp with Z/offset, second precision. */
  requestedEndTime?: string
  reason?: string
}

/** Presentation preflight only; submission always repeats the authoritative decision. */
export function precheckPlatformRoleAssignmentRequest(payload: SubmitPlatformRoleAssignmentRequestPayload) {
  return request.post<void>('/platform/role-assignment-requests/precheck', payload, { roleApprovalPrecheckErrorsLocally: true })
}

// Domain replay is authorized on every request; these endpoints do not use response-key caching.
export function submitPlatformRoleAssignmentRequest(payload: SubmitPlatformRoleAssignmentRequestPayload) {
  return request.post<PlatformRoleAssignmentRequestItem[]>('/platform/role-assignment-requests', payload, { roleApprovalSubmitForbiddenLocally: true })
}

export function approvePlatformRoleAssignmentRequest(id: RoleApprovalId, comment?: string, activationReviewDigest?: string) {
  return request.post<PlatformRoleAssignmentRequestItem>(`/platform/role-assignment-requests/${id}/approve`, {
    comment: comment ?? null,
    ...(activationReviewDigest ? { activationReviewDigest } : {}),
  }, { roleApprovalDecisionForbiddenLocally: true })
}

export function rejectPlatformRoleAssignmentRequest(id: RoleApprovalId, comment?: string) {
  return request.post<PlatformRoleAssignmentRequestItem>(`/platform/role-assignment-requests/${id}/reject`, {
    comment: comment ?? null,
  })
}

export function cancelPlatformRoleAssignmentRequest(id: RoleApprovalId) {
  return request.post<void>(`/platform/role-assignment-requests/${id}/cancel`)
}

export type ApprovalTargetUser = { userId: RoleApprovalId; username: string; displayName?: string }
export async function searchApprovalTargetUsers(keyword: string) {
  const query = keyword.trim()
  if (!query) return []
  return request.get<ApprovalTargetUser[]>('/platform/users/reference-options', {
    roleApprovalOptionsErrorsLocally: true,
    params: { keyword: query },
  })
}
