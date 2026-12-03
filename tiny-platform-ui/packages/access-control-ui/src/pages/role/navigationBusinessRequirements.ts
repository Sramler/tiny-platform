import type { NavigationGrantNode } from '../../api/role'

type Requirement = NavigationGrantNode['requirements'][number]

/** Classifications come from the current server catalog, never from a permission name or API verb. */
export function functionRequirements(node: NavigationGrantNode, group?: number): Requirement[] {
  const own = new Set((node.ownPermissionIds || []).map(String))
  return node.requirements.filter(row => (group === undefined || row.group === group) && !row.negated && own.has(String(row.permissionId)))
}

export function independentRequirements(node: NavigationGrantNode, group?: number): Requirement[] {
  const own = new Set(functionRequirements(node, group).map(row => String(row.permissionId)))
  return node.requirements.filter(row => (group === undefined || row.group === group) && !row.negated && !own.has(String(row.permissionId)))
}

export function uniqueBusinessRequirements(rows: Requirement[]): Requirement[] {
  return [...new Map(rows.map(row => [String(row.permissionId), row])).values()]
}
