import request, { type TinyRequestConfig } from '@tiny-platform/ui-infrastructure/utils/request'
import { resourceId } from './resourceId'
import type { WorkloadDependency } from './carrier'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'

export type Role = {
  id: string
  code?: string
  name: string
  description?: string
  /**
   * 角色记录所属租户ID，不是当前活动租户上下文。
   */
  recordTenantId?: number
}

export type RoleMember = { assignmentId: number; userId: number; username: string; status: string; startsAt: string; endsAt: string | null }
export type RoleMemberCandidate = { userId: number; username: string }
export type RoleMemberDelta = { addUserIds: number[]; removeAssignmentIds: number[]; activationReviewDigest?: string }

export type RolePermissionDelta = {
  addPermissionIds: number[]
  removePermissionIds: number[]
}

export function roleList(params: { page?: number; size?: number; name?: string; code?: string }) {
  return request.get('/sys/roles', { params, timeout: 30_000, readTimeoutLocally: true })
}

export function getRoleById(id: string) {
  return request.get<Role>(`/sys/roles/${id}`)
}

export type RoleDefinition = {
  code: string
  name: string
  description?: string
  enabled: boolean
  builtin: boolean
  riskLevel?: 'LOW' | 'NORMAL' | 'HIGH' | 'CRITICAL'
  approvalMode?: 'NONE' | 'ONE_STEP'
}
// Project editor state onto the command contract; identifiers and bindings are separate.
function definitionBody(data: RoleDefinition): RoleDefinition {
  const { code, name, description, enabled, builtin, riskLevel, approvalMode } = data
  return { code, name, description, enabled, builtin, riskLevel, approvalMode }
}
export function getRoleForEdit(id: string | number) {
  return request.get<RoleDefinition>(`/sys/roles/${grantIdentifier(id)}/edit`)
}
export function createRole(data: RoleDefinition) {
  return request.post<{ id: number }>('/sys/roles', definitionBody(data))
}
export function updateRole(id: string, data: RoleDefinition) {
  return request.put<void>(`/sys/roles/${id}`, definitionBody(data))
}
export function deleteRole(id: string) {
  return request.delete<void>(`/sys/roles/${id}`)
}

// 获取所有角色（不分页，适用于a-transfer）
export function getAllRoles() {
  return request.get<Role[]>('/sys/roles/all')
}

export function getRoleMembers(roleId: number) {
  return request.get<RoleMember[]>(`/sys/roles/${resourceId(roleId)}/members`).then(rows => rows.map(row => ({ ...row, assignmentId: resourceId(row.assignmentId), userId: resourceId(row.userId) })))
}
export function getRoleMemberCandidates(roleId: number, username?: string) {
  return request.get<RoleMemberCandidate[]>(`/sys/roles/${resourceId(roleId)}/member-candidates`, { params: { username, limit: 100 } }).then(rows => rows.map(row => ({ ...row, userId: resourceId(row.userId) })))
}
export function changeRoleMembers(roleId: number, delta: RoleMemberDelta) {
  return request.patch<void>(`/sys/roles/${resourceId(roleId)}/members`, { ...delta, addUserIds: delta.addUserIds.map(resourceId), removeAssignmentIds: delta.removeAssignmentIds.map(resourceId) })
}

// Share only concurrent reads in the same current authorization context; never cache a settled result.
const permissionReads = new Map<string, Promise<number[]>>()
let permissionReadEpoch = 0
function invalidatePermissionReads() { permissionReadEpoch++; permissionReads.clear() }
function roleGrantWrite<T>(write: () => Promise<T>): Promise<T> {
  invalidatePermissionReads()
  return write().finally(invalidatePermissionReads)
}
export function getRolePermissions(roleId: string | number, recheck = false) {
  const user = useAuth().user.value
  const key = JSON.stringify([permissionReadEpoch, roleId.toString(), user?.userId ?? user?.id, user?.activeScopeType, user?.activeTenantId, user?.activeScopeId, user?.permissionsVersion, recheck])
  const pending = permissionReads.get(key)
  if (pending) return pending
  const config: TinyRequestConfig | undefined = recheck ? { roleAuthorizationRecheckErrorsLocally: true } : undefined
  const result = (config ? request.get<number[]>(`/sys/roles/${roleId}/permissions`, config)
    : request.get<number[]>(`/sys/roles/${roleId}/permissions`)).then(ids => ids.map(resourceId))
    .finally(() => { if (permissionReads.get(key) === result) permissionReads.delete(key) })
  permissionReads.set(key, result)
  return result
}

// Explicit changes; the server reauthorizes every delegation at commit.
export function changeRolePermissions(roleId: number, payload: RolePermissionDelta) {
  return roleGrantWrite(() => request.patch<void>(`/sys/roles/${roleId}/permissions`, payload))
}

export type GrantConditionAttribute = { namespace: 'SUBJECT' | 'RESOURCE' | 'ENVIRONMENT'; name: string; type: 'TEXT' | 'FLAG' | 'INTEGER' }
export type GrantConditionView = { roleId: string; permissionId: string; revision: string; conditionDocument: string | null; attributes: GrantConditionAttribute[]; grantLimitsDocument?: string | null; grantLimitsRequired?: boolean; resourceType?: string; fieldRulesDocument?: string | null; readableFields?: string[]; writableFields?: string[]; fieldLabels?: Record<string, string> }
export type GrantConditionAddition = { permissionId: string; expectedRevision: string; conditionDocument: string; grantLimitsDocument?: string; fieldRulesDocument?: string }
export type GrantConditionBatch = { commandId: string; additions: GrantConditionAddition[]; removePermissionIds: string[] }
function grantIdentifier(value: string | number): string {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('Invalid grant identity')
  const id = String(value)
  if (!/^[1-9][0-9]{0,18}$/.test(id) || BigInt(id) > 9223372036854775807n) throw new Error('Invalid grant identity')
  return id
}
export function getGrantCondition(roleId: string | number, permissionId: string | number, preserveDraft = false) {
  const path = `/sys/roles/${grantIdentifier(roleId)}/permission-grants/${grantIdentifier(permissionId)}`
  return preserveDraft
    ? request.get<GrantConditionView>(path, { roleGrantDetailTemporaryErrorsLocally: true })
    : request.get<GrantConditionView>(path)
}
export function writeGrantConditions(roleId: string | number, command: GrantConditionBatch) {
  const { commandId } = command
  const additions = command.additions.map(({ permissionId, expectedRevision, conditionDocument, grantLimitsDocument, fieldRulesDocument }) => ({ permissionId: grantIdentifier(permissionId), expectedRevision, conditionDocument, ...(grantLimitsDocument === undefined ? {} : { grantLimitsDocument }), ...(fieldRulesDocument === undefined ? {} : { fieldRulesDocument }) }))
  const removePermissionIds = command.removePermissionIds.map(grantIdentifier)
  return roleGrantWrite(() => request.put<{ grants: GrantConditionView[]; removedPermissionIds: string[] }>(`/sys/roles/${grantIdentifier(roleId)}/permission-grants`, { commandId, additions, removePermissionIds }, { permissionGrantWriteForbiddenLocally: true }))
}

export type NavigationGrantNode = {
  workloadDependencies?: WorkloadDependency[]
  businessIssue?: string; dependencyRevision?: string; accountBaseline?: boolean; key: string; parentKey?: string | null; title: string; kind: 'DIRECTORY' | 'MENU' | 'TAB' | 'UI_ACTION'; enabled?: boolean; path?: string; actionKey?: string
  ownPermissionIds?: string[]; independentPermissionIds?: string[]
  requirements: { group: number; permissionId: string; negated: boolean; fixedGrantCondition?: string | null }[]
}
export type NavigationGrantSnapshot = { businessPermissionIds: string[]; businessRevision: string; revision: string; catalogRevision: string; nodes: NavigationGrantNode[]; selectedKeys: string[]; standalonePermissionIds?: string[] }
export type SharedScope = { nodeKey: string; group: number; permissionIds: string[]; replaceDifferentConditions: boolean }
export type NavigationGrantDelta = { sharedScopes?: SharedScope[]; expectedBusinessRevision?: string; explicitBusinessPermissionIds?: string[]; commandId: string; expectedRevision: string; catalogRevision: string; addKeys: string[]; removeKeys: string[]; businessConditions?: GrantConditionAddition[]; removeBusinessPermissionIds?: string[] }
export function getRoleNavigationGrants(roleId: string | number, recheck = false) {
  const url = `/sys/roles/${grantIdentifier(roleId)}/navigation-grants`
  const config: TinyRequestConfig = { roleAuthorizationRecheckErrorsLocally: true }
  return recheck ? request.get<NavigationGrantSnapshot>(url, config) : request.get<NavigationGrantSnapshot>(url)
}
export function writeRoleNavigationGrants(roleId: string | number, command: NavigationGrantDelta) {
  const { commandId, expectedRevision, catalogRevision, addKeys, removeKeys, businessConditions, removeBusinessPermissionIds, expectedBusinessRevision, explicitBusinessPermissionIds, sharedScopes } = command
  return roleGrantWrite(() => request.put<NavigationGrantSnapshot>(`/sys/roles/${grantIdentifier(roleId)}/navigation-grants`, { commandId, expectedRevision, catalogRevision, addKeys, removeKeys, ...(sharedScopes?.length ? { sharedScopes } : {}), ...(expectedBusinessRevision ? { expectedBusinessRevision } : {}), ...(explicitBusinessPermissionIds ? { explicitBusinessPermissionIds } : {}), ...(businessConditions?.length ? { businessConditions } : {}), ...(removeBusinessPermissionIds?.length ? { removeBusinessPermissionIds } : {}) }, { navigationGrantWriteForbiddenLocally: true }))
}
