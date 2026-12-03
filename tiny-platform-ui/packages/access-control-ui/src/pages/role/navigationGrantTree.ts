import type { NavigationGrantNode } from '../../api/role'
export function navigationIndex(nodes: NavigationGrantNode[]) {
  const index = new Map(nodes.map(node => [node.key, node]))
  if (index.size !== nodes.length) throw new Error('导航目录包含重复标识')
  for (const node of nodes) {
    const visited = new Set<string>(); let current: NavigationGrantNode | undefined = node
    while (current) {
      if (visited.has(current.key)) throw new Error('导航目录存在循环依赖')
      visited.add(current.key)
      if (current.parentKey && !index.has(current.parentKey)) throw new Error('导航目录缺少必要父项，请重新读取')
      current = current.parentKey ? index.get(current.parentKey) : undefined
    }
  }
  return index
}
export function selectNavigation(nodes: NavigationGrantNode[], selected: string[], key: string) {
  const index = navigationIndex(nodes); const result = new Set(selected)
  let node = index.get(key)
  if (!node) throw new Error('导航项不在当前可授权目录中')
  while (node) { result.add(node.key); node = node.parentKey ? index.get(node.parentKey) : undefined }
  return [...result]
}
export function navigationRemoval(nodes: NavigationGrantNode[], selected: string[], key: string) {
  const index = navigationIndex(nodes)
  return selected.filter(candidate => {
    let node = index.get(candidate)
    while (node) { if (node.key === key) return true; node = node.parentKey ? index.get(node.parentKey) : undefined }
    return false
  })
}
export function navigationRequirementsMet(node: NavigationGrantNode, permissions: Set<string>) {
  if (node.businessIssue) return false
  if (node.kind === 'DIRECTORY') return true
  if (!node.requirements.length) return false
  const groups = new Map<number, boolean[]>()
  for (const requirement of node.requirements) {
    const group = groups.get(requirement.group) || []
    group.push(requirement.negated ? !permissions.has(String(requirement.permissionId)) : permissions.has(String(requirement.permissionId)))
    groups.set(requirement.group, group)
  }
  return [...groups.values()].some(group => group.every(Boolean))
}

/** Static role-binding diagnostics only, not a PBAC allow/deny decision. */
export function navigationRequirementReason(node: NavigationGrantNode, permissions: Set<string>): string {
  if (node.accountBaseline) return '—'
  if (node.businessIssue) return node.businessIssue
  if (!node.enabled && node.enabled !== undefined) return '节点已停用'
  if (node.kind === 'DIRECTORY') return ''
  if (!node.requirements.length) return '未配置业务权限关联'
  if (navigationRequirementsMet(node, permissions)) return ''
  const groups = new Map<number, string[]>()
  for (const r of node.requirements) {
    const reasons = groups.get(r.group) || []
    const held = permissions.has(String(r.permissionId))
    if (!r.negated && !held) reasons.push('未绑定权限 ID ' + r.permissionId)
    if (r.negated && held) reasons.push('与排除权限 ID ' + r.permissionId + ' 冲突')
    groups.set(r.group, reasons)
  }
  return [...groups.entries()].map(([id, reasons]) => '条件组 ' + id + '：' + reasons.join('、')).join('；或 ')
}
