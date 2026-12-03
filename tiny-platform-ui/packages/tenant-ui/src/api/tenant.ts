import request from '@tiny-platform/ui-infrastructure/utils/request'

export type Tenant = {
  id: number
  profileRevision?: string | number
  code: string
  name: string
  domain?: string
  enabled?: boolean
  lifecycleStatus?: string
  planCode?: string
  expiresAt?: string
  maxUsers?: number
  maxStorageGb?: number
  contactName?: string
  contactEmail?: string
  contactPhone?: string
  remark?: string
  createdAt?: string
  updatedAt?: string
}

export type TenantListParams = {
  code?: string
  name?: string
  domain?: string
  enabled?: boolean
  lifecycleStatus?: string
  includeDeleted?: boolean
  page?: number
  size?: number
}

type PageResponse<T> = {
  content?: T[]
  totalElements?: number
}

export type TenantPermissionSummary = {
  tenantId: number
  totalRoles: number
  enabledRoles: number
  totalPermissions: number
  assignedPermissions: number
  totalCarriers: number
  boundCarriers: number
  menuCarriers: number
  uiActionCarriers: number
  apiEndpointCarriers: number
}

export type PlatformTemplateDiffType = 'MISSING_IN_TENANT' | 'EXTRA_IN_TENANT' | 'CHANGED'

export type PlatformTemplateFieldDiff = {
  platformValue: string
  tenantValue: string
}

export type PlatformTemplateEntryDiff = {
  carrierType: string
  key: string
  platformCarrierId?: number
  tenantCarrierId?: number
  diffType: PlatformTemplateDiffType
  fieldDiffs: Record<string, PlatformTemplateFieldDiff>
}

export type PlatformTemplateDiffResult = {
  tenantId: number
  summary: {
    totalPlatformEntries: number
    totalTenantEntries: number
    missingInTenant: number
    extraInTenant: number
    changed: number
  }
  diffs: PlatformTemplateEntryDiff[]
}

export type TenantPrecheckIssue = {
  code: string
  field: string
  message: string
}

export type TenantInitializationSummary = {
  tenantCode?: string
  tenantName?: string
  initialAdminUsername?: string
  platformTemplateReady: boolean
  defaultRoleCount: number
  defaultMenuCount: number
  defaultPermissionCount: number
  defaultUiActionCount: number
  defaultApiEndpointCount: number
}

export type TenantPrecheckResponse = {
  ok: boolean
  blockingIssues: TenantPrecheckIssue[]
  warnings: TenantPrecheckIssue[]
  initializationSummary?: TenantInitializationSummary
}

export type TenantCreateResponse = {
  // 后端 Long 按字符串序列化以避免浏览器 Number 精度丢失。
  id?: string | number
  code?: string
  name?: string
}

export function tenantScopeCandidates(name = '', page = 0) {
  return request.get<PageResponse<Tenant>>('/sys/tenants', { params: { name, page, size: 20, enabled: true, lifecycleStatus: 'ACTIVE' }, workloadScopeLookupErrorsLocally: true })
}

export function tenantList(params: TenantListParams) {
  return request.get<PageResponse<Tenant>>('/sys/tenants', { params })
}

export function getTenantById(id: string | number) {
  return request.get<Tenant>(`/sys/tenants/${id}`)
}

export function getTenantForEdit(id: string | number) {
  return request.get<Tenant>(`/sys/tenants/${id}/edit`)
}

export function getTenantPermissionSummary(id: string | number) {
  return request.get<TenantPermissionSummary>(`/sys/tenants/${id}/permission-summary`)
}

export function diffTenantPlatformTemplate(id: string | number) {
  return request.get<PlatformTemplateDiffResult>(`/sys/tenants/${id}/platform-template/diff`)
}

export type TenantProvisionPrepared = {
  confirmationId: string
  processDefinitionId: string
  inputHash: string
  scopeType: string
  recordTenantId: string | null
  preview: Record<string, unknown>
}
export type TenantProvisionSubmitted = { status: 'PENDING_APPROVAL'; requestId: string; processInstanceId: string }
export function createTenant(command: { expectedDefinitionId: string; confirmationId: string }) {
  return request.post<TenantProvisionSubmitted>('/sys/tenants', command)
}
export function precheckTenantCreate(command: { expectedDefinitionId: string; input: Record<string, unknown> }) {
  return request.post<TenantProvisionPrepared>('/sys/tenants/precheck', command)
}

export type TenantProfileDelta = Partial<Pick<Tenant, 'code' | 'name' | 'enabled'>> & {
  domain?: string | null
  planCode?: string | null
  expiresAt?: string | null
  maxUsers?: number | null
  maxStorageGb?: number | null
  contactName?: string | null
  contactEmail?: string | null
  contactPhone?: string | null
  remark?: string | null
}

export function updateTenant(id: string | number, expectedRevision: string, changes: TenantProfileDelta) {
  return request.put<void>(`/sys/tenants/${id}`, { expectedRevision, changes })
}

export function freezeTenant(id: string | number) {
  return request.post<void>(`/sys/tenants/${id}/freeze`)
}

export function unfreezeTenant(id: string | number) {
  return request.post<void>(`/sys/tenants/${id}/unfreeze`)
}

export function decommissionTenant(id: string | number) {
  return request.post<void>(`/sys/tenants/${id}/decommission`)
}

export function deleteTenant(id: string | number) {
  return request.delete<void>(`/sys/tenants/${id}`)
}

export function deleteTenants(ids: Array<string | number>) {
  return request.post<void>('/sys/tenants/batch-delete', { ids: ids.map(String) })
}
