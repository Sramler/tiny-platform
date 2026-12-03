import request from '@tiny-platform/ui-infrastructure/utils/request'

export type AuditDomain = 'tenant' | 'platform'
export type AuditLog = {
  id: number
  tenantId: number | null
  eventType: string
  actorUserId: number | null
  targetUserId: number | null
  scopeType: string | null
  scopeId: number | null
  roleId: number | null
  module: string | null
  resourcePermission: string | null
  eventDetail: string | null
  result: string
  resultReason: string | null
  ipAddress: string | null
  createdAt: string
}
function authorizationBase(domain: AuditDomain) {
  return domain === 'platform' ? '/platform/audit/authorization' : '/sys/audit/authorization'
}

export type AuditEventTypeCount = {
  eventType: string
  count: number
}

export type AuthorizationAuditSummary = {
  totalCount: number
  decisionAllowCount: number
  decisionDenyCount: number
  sourceRejectedCount: number
  mutationSuccessCount: number
  otherCount: number
  eventTypeCounts: AuditEventTypeCount[]
}

export type AuthenticationAuditLog = {
  id: number
  tenantId: number | null
  userId: number | null
  username: string
  eventType: string
  success: boolean
  authenticationProvider: string | null
  authenticationFactor: string | null
  ipAddress: string | null
  userAgent: string | null
  sessionReference: string | null
  tokenId: string | null
  tenantResolutionCode: string | null
  tenantResolutionSource: string | null
  createdAt: string
}

export type AuthenticationAuditSummary = {
  totalCount: number
  successCount: number
  failureCount: number
  loginSuccessCount: number
  loginFailureCount: number
  eventTypeCounts: AuditEventTypeCount[]
}

export type AuthorizationAuditQueryParams = {
  tenantId?: number | string
  page?: number
  size?: number
  eventType?: string
  actorUserId?: number | string
  targetUserId?: number | string
  result?: string
  resourcePermission?: string
  detailReason?: string
  carrierType?: string
  requirementGroup?: number
  decision?: string
  reason?: string
  ticketId?: string
  startTime?: string
  endTime?: string
}

export type AuthenticationAuditQueryParams = {
  page?: number
  size?: number
  tenantId?: number | string
  userId?: number | string
  username?: string
  eventType?: string
  success?: boolean
  reason?: string
  ticketId?: string
  startTime?: string
  endTime?: string
}

// The platform audit query may legitimately finish after the default 5 s network probe.
// Give its 10 s server transaction time to return an explicit outcome.
function authorizationQueryOptions(params: AuthorizationAuditQueryParams, domain: AuditDomain) {
  return domain === 'platform' ? { params, timeout: 15_000 } : { params }
}

export function listAuditLogs(params: AuthorizationAuditQueryParams, domain: AuditDomain = 'tenant') {
  return request.get<{ content: AuditLog[]; totalElements: number }>(authorizationBase(domain), authorizationQueryOptions(params, domain))
}

export function getAuthorizationAuditSummary(params: Omit<AuthorizationAuditQueryParams, 'page' | 'size'>, domain: AuditDomain = 'tenant') {
  return request.get<AuthorizationAuditSummary>(`${authorizationBase(domain)}/summary`, authorizationQueryOptions(params, domain))
}

export function exportAuthorizationAuditLogs(params: Omit<AuthorizationAuditQueryParams, 'page' | 'size'>, domain: AuditDomain = 'tenant') {
  return request.get<Blob>(`${authorizationBase(domain)}/export`, {
    params,
    responseType: 'blob' as any,
  })
}

function authenticationBase(domain: AuditDomain) {
  return domain === 'platform' ? '/platform/audit/authentication' : '/sys/audit/authentication'
}

export function listAuthenticationAuditLogs(params: AuthenticationAuditQueryParams, domain: AuditDomain = 'tenant') {
  return request.get<{ content: AuthenticationAuditLog[]; totalElements: number }>(
    authenticationBase(domain),
    { params },
  )
}

export function getAuthenticationAuditSummary(params: Omit<AuthenticationAuditQueryParams, 'page' | 'size'>, domain: AuditDomain = 'tenant') {
  return request.get<AuthenticationAuditSummary>(`${authenticationBase(domain)}/summary`, { params })
}

export function exportAuthenticationAuditLogs(params: Omit<AuthenticationAuditQueryParams, 'page' | 'size'>, domain: AuditDomain = 'tenant') {
  return request.get<Blob>(`${authenticationBase(domain)}/export`, {
    params,
    responseType: 'blob' as any,
  })
}

export function purgeAuditLogs(retentionDays: number, domain: AuditDomain = 'tenant') {
  return request.delete(`${authorizationBase(domain)}/purge`, {
    params: { retentionDays },
  })
}
