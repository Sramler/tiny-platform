import request from '@tiny-platform/ui-infrastructure/utils/request'
import { normalizeCarrier, type CarrierItem } from './carrier'
import type { MenuItem } from './menu'
import { resourceId } from './resourceId'

export type MenuUsageReference = { targetMenuId: string; apiEndpointId: string; usage: 'REFERENCE_PICKER' }
export type MenuUsageReferencesView = {
  revision: string
  references: MenuUsageReference[]
  targets: MenuItem[]
  endpoints: CarrierItem[]
  candidates: MenuUsageReference[]
  incoming: (MenuUsageReference & {sourceMenuId:string})[]
  sources: MenuItem[]
}
export async function getMenuUsageReferences(pageId: number): Promise<MenuUsageReferencesView> {
  const value = await request.get<MenuUsageReferencesView>(`/sys/menus/${resourceId(pageId)}/usage-references`)
  return {
    ...value,
    references: value.references.map(row => ({ ...row, targetMenuId: String(row.targetMenuId), apiEndpointId: String(row.apiEndpointId) })),
    targets: value.targets.map(row => ({ ...row, id: resourceId(row.id!) })),
    endpoints: value.endpoints.map(normalizeCarrier),
    candidates: (value.candidates || []).map(row=>({...row,targetMenuId:String(row.targetMenuId),apiEndpointId:String(row.apiEndpointId)})),
    incoming: (value.incoming || []).map(row=>({...row,sourceMenuId:String(row.sourceMenuId),targetMenuId:String(row.targetMenuId),apiEndpointId:String(row.apiEndpointId)})),
    sources: (value.sources || []).map(row=>({...row,id:resourceId(row.id!)})),
  }
}
export function saveMenuUsageReferences(pageId: number, expectedRevision: string, references: MenuUsageReference[]) {
  return request.put<void>(`/sys/menus/${resourceId(pageId)}/usage-references`, { expectedRevision, references })
}
