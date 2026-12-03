import request, { type TinyRequestConfig } from '@tiny-platform/ui-infrastructure/utils/request'

export type PlatformRoleOption = {
  roleId: string | number
  assignmentId?: string
  assignmentRevision?: string
  assignmentStartTime?: string
  assignmentEndTime?: string | null
  assignmentStatus?: string
  assignmentEffectiveStatus?: string
  code: string
  name: string
  description?: string
  enabled?: boolean
  builtin?: boolean
  /** 与后端 role.risk_level 对齐 */
  riskLevel?: string
  /** NONE | ONE_STEP — ONE_STEP 须走审批申请，不可直写绑定 */
  approvalMode?: string
}

export function listPlatformRoleOptions(params?: { keyword?: string; limit?: number; targetUserId?: string | number; actionType?: 'GRANT' | 'REVOKE' }) {
  const config: TinyRequestConfig = {
    // The application lookup checks each candidate against the selected user and proposed action.
    ...(params?.targetUserId && params.actionType ? { roleApprovalOptionsErrorsLocally: true, timeout: 30_000 } : {}),
    params: {
      keyword: params?.keyword,
      targetUserId: params?.targetUserId,
      actionType: params?.actionType,
      limit: params?.limit ?? 200,
    },
  }
  return request.get<PlatformRoleOption[]>('/platform/roles/options', config)
}
