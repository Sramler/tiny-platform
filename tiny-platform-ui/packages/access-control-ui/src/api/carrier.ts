import request from '@tiny-platform/ui-infrastructure/utils/request'
import { resourceId, optionalResourceId } from './resourceId'

export type CarrierKind = 'UI_ACTION' | 'API_ENDPOINT'
export interface CarrierRequirement { requiredPermissionId: number; group: number; negated: boolean; permissionCode?: string; permissionName?: string }
export interface CarrierRequirements { revision: string; values: CarrierRequirement[] }
export interface CarrierRequirementsChange { expectedRevision: string; values: CarrierRequirement[] }
export interface UiActionDefinition { presentationKind: 'TAB' | 'UI_ACTION'; name: string; title: string; actionKey: string; pagePath: string; parentMenuId: number | null; parentUiActionId?: number | null; sort: number; enabled: boolean }
export interface ApiEndpointDefinition { name: string; title: string; uri: string; method: string; enabled: boolean }
export type CarrierDefinition = UiActionDefinition | ApiEndpointDefinition
/** A deployed execution dependency read from the catalog, independent of service grant state. */
export interface WorkloadDependency {
  executionPoint: string
  workloadCode: string
  displayName: string
  phase: 'SUBMIT'
}
export interface OperationResourceAttributes {
  status: 'REGISTERED' | 'UNREGISTERED' | 'NOT_APPLICABLE'
  executionPoint: string
  action: string | null
  resourceType: string | null
  attributes: { namespace: string; name: string; type: string }[]
  coverage: 'DIRECT_ENTRY_ONLY'
  workloadDependencies?: WorkloadDependency[]
}
export interface HttpResourceAttributes {
  status: 'REGISTERED' | 'UNREGISTERED' | 'AMBIGUOUS'; bindingId: string | null; scope: string | null
  tenantExecutionPoint: string | null; platformExecutionPoint: string | null; resourceExpression: string | null
  credentialAdmission: string | null; attributesAvailable: boolean
  variants?: { bindingId: string; method: string; template: string; scope: string; tenantExecutionPoint: string | null; platformExecutionPoint: string | null; resourceExpression: string; credentialAdmission: string; tenantOperation?: OperationResourceAttributes | null; platformOperation?: OperationResourceAttributes | null; executionCommands?: { commandKey: string; tenantOperation?: OperationResourceAttributes | null; platformOperation?: OperationResourceAttributes | null }[] }[]
}
export interface CarrierItem {
  httpResource?: HttpResourceAttributes | null
  functionReference?: boolean
  functionReferenceFixed?: boolean
  referenceTarget?: { id: number; name: string; title?: string | null; pageTitle?: string | null } | null
  id: number; kind: CarrierKind; tenantId: number | null; name: string; title: string; enabled: boolean
  presentationKind?: 'TAB' | 'UI_ACTION'; actionKey?: string; pagePath?: string; parentMenuId?: number | null; parentUiActionId?: number | null; sort?: number
  uri?: string; method?: string; createdBy?: number | null
}
export function carrierRoot(kind: CarrierKind) {
  if (kind === 'UI_ACTION') return '/sys/ui-actions'
  if (kind === 'API_ENDPOINT') return '/sys/api-endpoints'
  throw new Error('未知载体类型')
}
function target(kind: CarrierKind, id: number) {
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('无效载体标识')
  return `${carrierRoot(kind)}/${id}`
}
export function listCarriers(kind: CarrierKind, query: { name?: string; keyword?: string; method?: string; enabled?: boolean; limit?: number; offset?: number; parentMenuId?: number }): Promise<CarrierItem[]> {
  return request.get<CarrierItem[]>(carrierRoot(kind), { params: query }).then(rows => rows.map(normalizeCarrier))
}
export interface CarrierPage { content: CarrierItem[]; totalElements: number }
function carrierPageTotal(value: unknown): number {
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^(0|[1-9]\d*)$/.test(value))) throw new Error('无效资源总数')
  const total = Number(value)
  if (!Number.isSafeInteger(total) || total < 0) throw new Error('资源总数超出安全范围')
  return total
}
export function listCarrierPage(kind: CarrierKind, query: { name?: string; identifier?: string; enabled?: boolean; limit: number; offset: number; referenceSourceId?: number; referenceTargetId?: number }): Promise<CarrierPage> {
  return request.get<{ content: CarrierItem[]; totalElements: number | string }>(carrierRoot(kind), { params: { ...query, paged: true } })
    .then(page => ({ ...page, totalElements: carrierPageTotal(page.totalElements), content: page.content.map(normalizeCarrier) }))
}
export function getCarrier(kind: CarrierKind, id: number): Promise<CarrierItem> { return request.get<CarrierItem>(target(kind, id)).then(normalizeCarrier) }
export function getCarrierForEdit(kind: CarrierKind, id: number): Promise<CarrierItem> { return request.get<CarrierItem>(`${target(kind, id)}/edit`).then(normalizeCarrier) }
export function createCarrier(kind: CarrierKind, definition: CarrierDefinition): Promise<{ id: number }> { return request.post<{ id: number }>(carrierRoot(kind), definition, { resourceWriteErrorsLocally: true }).then(result => ({ id: resourceId(result.id) })) }
export function editCarrier(kind: CarrierKind, id: number, definition: CarrierDefinition): Promise<void> { return request.put(target(kind, id), definition, { resourceWriteErrorsLocally: true }) }
export function deleteCarrier(kind: CarrierKind, id: number): Promise<void> { return request.delete(target(kind, id), { resourceWriteErrorsLocally: true }) }
export function getCarrierRequirements(kind: CarrierKind, id: number): Promise<CarrierRequirements> { return request.get<CarrierRequirements>(`${target(kind, id)}/requirements`).then(result => ({ ...result, values: result.values.map(value => ({ ...value, requiredPermissionId: resourceId(value.requiredPermissionId) })) })) }
export function replaceCarrierRequirements(kind: CarrierKind, id: number, requirements: CarrierRequirementsChange): Promise<void> { return request.put(`${target(kind, id)}/requirements`, requirements, { resourceWriteErrorsLocally: true }) }

export function deleteCarriers(kind: CarrierKind, ids: number[]): Promise<void> {
  if (!ids.length || ids.length > 100 || new Set(ids).size !== ids.length || ids.some(id => !Number.isSafeInteger(id) || id <= 0)) throw new Error('无效批量载体标识')
  return request.post(`${carrierRoot(kind)}/batch/delete`, { ids })
}

/** The web JSON contract serializes Long values as strings; keep safe numeric IDs at this UI boundary. */
export function normalizeCarrier(row: CarrierItem): CarrierItem {
  const target = row.referenceTarget
  return {
    ...row,
    id: resourceId(row.id),
    tenantId: optionalResourceId(row.tenantId),
    parentMenuId: optionalResourceId(row.parentMenuId),
    parentUiActionId: optionalResourceId(row.parentUiActionId),
    referenceTarget: target ? { ...target, id: resourceId(target.id) } : target,
  }
}

export interface OperationVerificationRequirement { action: string; revision: string; required: boolean; methods: ('PASSWORD' | 'TOTP')[]; maxAgeSeconds: number; mandatoryChecks?: string[] }
export function getOperationVerification(id: number, action: string): Promise<OperationVerificationRequirement> { return request.get(`${target('API_ENDPOINT', id)}/operation-verification`, { params: { action }, operationVerificationConfigErrorsLocally: true }) }
export function saveOperationVerification(id: number, desired: OperationVerificationRequirement): Promise<OperationVerificationRequirement> { return request.put(`${target('API_ENDPOINT', id)}/operation-verification`, { action: desired.action, revision: desired.revision, required: desired.required, methods: desired.methods, maxAgeSeconds: desired.maxAgeSeconds }, { operationVerificationConfigErrorsLocally: true }) }
