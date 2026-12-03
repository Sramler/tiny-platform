import request from '@tiny-platform/ui-infrastructure/utils/request'
import { normalizeCarrier, type CarrierItem } from './carrier'
import { resourceId, optionalResourceId } from './resourceId'
export type DependencyOwner = 'MENU' | 'UI_ACTION'
export type DependencyPurpose = 'EXECUTE' | 'AUXILIARY_READ' | 'REFERENCE_QUERY' | 'VALIDATION' | 'REFRESH' | 'LEGACY'
export type DependencyAuthorizationRelation = 'CURRENT_ACTION' | 'INDEPENDENT_ACTION'
export interface DependencyLink {
  apiEndpointId: number
  purpose: DependencyPurpose
  authorizationRelation: DependencyAuthorizationRelation
  businessAction: string | null
  executionPoint?: string | null
}
export interface DependencyLinkView extends DependencyLink {
  dependencyUsage: 'REQUIRED' | 'OPTIONAL_GESTURE'
  managed: boolean
  validationStatus: 'VALID' | 'UNRESOLVED' | 'INVALID'
  issue: string | null
  actualAction: string | null
  executionPoint: string | null
}
export interface DependencyView { revision: string; declared: boolean; scope: 'PLATFORM' | 'TENANT'; links: DependencyLinkView[]; endpoints: CarrierItem[]; optionalGestureEndpointIds: number[]; executionProvidedByReference?: boolean }
export interface DependencyChange { expectedRevision: string; declared: boolean; links: DependencyLink[] }
function root(owner: DependencyOwner, id: number) {
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('无效关联主体')
  return `/sys/${owner === 'MENU' ? 'menus' : 'ui-actions'}/${id}/api-dependencies`
}
export function getApiDependencies(owner: DependencyOwner, id: number): Promise<DependencyView> { return request.get<DependencyView>(root(owner, id)).then(value => ({ ...value, links: value.links.map(link => ({ ...link, apiEndpointId: resourceId(link.apiEndpointId) })), endpoints: value.endpoints.map(normalizeCarrier), optionalGestureEndpointIds: value.optionalGestureEndpointIds.map(resourceId) })) }
export function saveApiDependencies(owner: DependencyOwner, id: number, command: DependencyChange): Promise<void> { return request.put(root(owner, id), command, { resourceWriteErrorsLocally: true }) }

export interface ApiDependentOwner {
  kind: DependencyOwner
  id: number
  title: string
  name: string
  presentationKind: 'PAGE' | 'TAB' | 'UI_ACTION'
  parentMenuId: number | null
  parentUiActionId: number | null
  pageTitle: string | null
  tabTitle: string | null
  enabled: boolean
  dependencyUsage?: 'REQUIRED' | 'OPTIONAL_GESTURE'
}
export interface ApiDependentsView { owners: ApiDependentOwner[]; restricted: boolean }
export function getApiDependents(id: number): Promise<ApiDependentsView> {
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('无效接口标识')
  return request.get<ApiDependentsView>(`/sys/api-endpoints/${id}/dependents`).then(value => ({ ...value, owners: value.owners.map(row => ({ ...row, id: resourceId(row.id), parentMenuId: optionalResourceId(row.parentMenuId), parentUiActionId: optionalResourceId(row.parentUiActionId) })) }))
}
