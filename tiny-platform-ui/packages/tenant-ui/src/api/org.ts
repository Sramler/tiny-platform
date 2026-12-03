import request from '@tiny-platform/ui-infrastructure/utils/request'

export type OrgUnit = {
  id: string
  tenantId: string
  parentId: string | null
  unitType: string
  code: string
  name: string
  sortOrder: number | null
  status: string
  createdAt: string
  createdBy: string | null
  updatedAt: string
  children?: OrgUnit[]
}

export type OrganizationAffiliation = {
  tenantId: string
  userId: string
  unitId: string
  revision: string
  administrativePrimary: boolean
  status: 'ACTIVE' | 'INACTIVE'
  joinedAt: string | null
  leftAt: string | null
}
export type AffiliationCommand = { commandId: string; expectedRevision: string; administrativePrimary: boolean; status: 'ACTIVE' | 'INACTIVE' }
function stableId(value: string) { if (typeof value !== 'string' || !/^[1-9][0-9]{0,18}$/.test(value) || BigInt(value) > 9223372036854775807n) throw new Error('Invalid stable ID'); return value }

export function getOrgTree() {
  return request.get<OrgUnit[]>('/sys/org/tree')
}

export function getOrgList() {
  return request.get<OrgUnit[]>('/sys/org/list')
}

export function getOrgById(id: string) {
  if (typeof id !== 'string' || !/^[1-9][0-9]{0,18}$/.test(id) || BigInt(id) > 9223372036854775807n) throw new Error('Invalid organization ID')
  return request.get<OrgUnit>(`/sys/org/${id}`)
}

export type OrganizationDefinition = { unitType: 'ORG' | 'DEPT'; code: string; name: string; parentId: string | null; sortOrder: number; status: 'ACTIVE' | 'DISABLED' }
export type OrganizationDefinitionView = { id: string; tenantId: string; revision: string; definition: OrganizationDefinition }
export type OrganizationDefinitionCommand = { commandId: string; expectedRevision: string; definition: OrganizationDefinition }
export function getOrganizationDefinition(id: string) { return request.get<OrganizationDefinitionView>(`/sys/organization-commands/${stableId(id)}`) }
export function createOrg(command: OrganizationDefinitionCommand) { return request.post<OrganizationDefinitionView>('/sys/organization-commands', command) }
export function updateOrg(id: string, command: OrganizationDefinitionCommand) { return request.put<OrganizationDefinitionView>(`/sys/organization-commands/${stableId(id)}`, command) }
export function deleteOrg(id: string, command: { commandId: string; expectedRevision: string }) { return request.delete(`/sys/organization-commands/${stableId(id)}`, { data: command }) }

export function listUnitAffiliations(unitId: string) {
  return request.get<OrganizationAffiliation[]>(`/sys/organization-affiliations/unit/${stableId(unitId)}`)
}
export function listAccountAffiliations(userId: string) {
  return request.get<OrganizationAffiliation[]>(`/sys/organization-affiliations/user/${stableId(userId)}`)
}
export function writeOrganizationAffiliation(unitId: string, userId: string, command: AffiliationCommand) {
  return request.put<OrganizationAffiliation>(`/sys/organization-affiliations/user/${stableId(userId)}/unit/${stableId(unitId)}`, {
    commandId: command.commandId, expectedRevision: command.expectedRevision,
    administrativePrimary: command.administrativePrimary, status: command.status,
  })
}
