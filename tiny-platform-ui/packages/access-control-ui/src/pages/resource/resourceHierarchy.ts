import type { MenuItem } from '../../api/menu'
import type { CarrierItem } from '../../api/carrier'
export interface ResourceNode {
  key: string; id: number; kind: 'MENU' | 'UI_ACTION'; title: string; resourceType: string
  path: string; actionKey: string; enabled: boolean; children?: ResourceNode[]; issue?: string
}
/** Carrier keys are namespaced. An action is attached only by its explicit owning page/parent. */
export function resourceHierarchy(menus: MenuItem[], actions: CarrierItem[]): ResourceNode[] {
  actions = actions.map(item => ({ ...item, id: Number(item.id), parentMenuId: item.parentMenuId == null ? null : Number(item.parentMenuId), parentUiActionId: item.parentUiActionId == null ? null : Number(item.parentUiActionId) }))
  const pages = new Map<number, ResourceNode>(), nodes = new Map<number, ResourceNode>()
  const roots: ResourceNode[] = []
  function menu(items: MenuItem[]): ResourceNode[] { return items.flatMap(item => {
    if (!Number.isSafeInteger(Number(item.id))) return []
    const node: ResourceNode = { key: `MENU:${item.id}`, id: Number(item.id), kind: 'MENU', title: item.title || item.name,
      resourceType: Number(item.type) === 0 ? '目录' : '页面', path: item.url || '', actionKey: '', enabled: Boolean(item.enabled) }
    pages.set(node.id, node); const children = menu(item.children || []); if (children.length) node.children = children
    return [node]
  }) }
  roots.push(...menu(menus))
  for (const item of actions) nodes.set(item.id, { key: `UI_ACTION:${item.id}`, id: item.id, kind: 'UI_ACTION', title: item.title || item.name,
    resourceType: item.presentationKind === 'TAB' ? '页签' : '按钮', path: item.pagePath || '', actionKey: item.actionKey || '', enabled: item.enabled })
  for (const item of actions) {
    const node = nodes.get(item.id)!, page = pages.get(Number(item.parentMenuId))
    const parentItem = item.parentUiActionId == null ? undefined : actions.find(row => row.id === item.parentUiActionId)
    let parent = item.parentUiActionId == null ? page : nodes.get(item.parentUiActionId)
    const seen = new Set<number>([item.id]); let cursor = parentItem
    while (cursor) { if (seen.has(cursor.id)) { parent = undefined; break }; seen.add(cursor.id); cursor = actions.find(row => row.id === cursor?.parentUiActionId) }
    if (!page || page.resourceType !== '页面' || page.path !== node.path || parentItem && (parentItem.presentationKind !== 'TAB' || parentItem.parentMenuId !== item.parentMenuId || parentItem.pagePath !== item.pagePath)) parent = undefined
    if (parent) (parent.children ||= []).push(node)
    else { node.issue = '关联缺失或父链异常'; roots.push(node) }
  }
  return roots
}
export function filterResourceHierarchy(nodes: ResourceNode[], query: string): ResourceNode[] {
  const term = query.trim().toLowerCase(); if (!term) return nodes
  return nodes.flatMap(node => {
    if ([node.title, node.path, node.actionKey].some(value => value.toLowerCase().includes(term))) return [node]
    const children = filterResourceHierarchy(node.children || [], term)
    return children.length ? [{ ...node, children }] : []
  })
}
