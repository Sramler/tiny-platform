type VisibleMenu = { readonly url?: string; readonly hidden?: boolean; readonly enabled?: boolean; readonly children?: readonly VisibleMenu[] }

// Structural detail relationships only; these never grant a business operation.
const detailParents = new Map([
  ['/tenant/memberships', '/system/user'],
  ['/platform/tenants', '/system/tenant'],
  ['/scheduling/chain/detail', '/scheduling/chain'],
  ['/scheduling/chain/history', '/scheduling/chain'],
  ['/platform/scheduling/chain/detail', '/platform/scheduling/chain'],
  ['/platform/scheduling/chain/history', '/platform/scheduling/chain'],
])
// Existing module tab routes are views of these exact server-menu pages, not arbitrary descendants.
for (const [parent, tabs] of [
  ['/platform/dicts', ['type', 'item', 'overrides']],
  ['/platform/audit', ['authentication', 'authorization']],
  ['/platform/role-constraints', ['hierarchy', 'mutex', 'prerequisite', 'cardinality', 'violations']],
  ['/platform/scheduling', ['chain', 'task', 'task-type', 'logs', 'history', 'audit', 'cluster']],
  ['/platform/process', ['modeling', 'deployment', 'definition', 'instance', 'task']],
] as const) {
  for (const tab of tabs) detailParents.set(`${parent}/${tab}`, parent)
}

export function visibleBusinessRoute(path: string, menus: readonly VisibleMenu[]): boolean {
  const visible = new Set<string>()
  const visit = (items: readonly VisibleMenu[]) => {
    for (const item of items) {
      if (item.enabled === false) continue
      if (item.url?.startsWith('/') && !item.url.startsWith('//')) visible.add(item.url)
      if (item.children) visit(item.children)
    }
  }
  visit(menus)
  if (visible.has(path)) return true
  let parent = detailParents.get(path) ?? (/^\/platform\/tenants\/[^/]+$/.test(path) ? '/platform/tenants' : undefined)
  while (parent !== undefined) {
    if (visible.has(parent)) return true
    parent = detailParents.get(parent)
  }
  return false
}
