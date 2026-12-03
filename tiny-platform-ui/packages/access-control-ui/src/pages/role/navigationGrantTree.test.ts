import { describe, expect, it } from 'vitest'
import { navigationIndex, navigationRemoval, navigationRequirementsMet, selectNavigation } from './navigationGrantTree'
import type { NavigationGrantNode } from '../../api/role'
const nodes: NavigationGrantNode[] = [
  { key: 'menu:1', parentKey: null, title: '目录', kind: 'MENU', requirements: [] },
  { key: 'menu:2', parentKey: 'menu:1', title: '页面', kind: 'MENU', requirements: [] },
  { key: 'ui-action:1', parentKey: 'menu:2', title: '查看', kind: 'UI_ACTION', requirements: [{ group: 1, permissionId: '9', negated: false }] },
  { key: 'ui-action:2', parentKey: 'menu:2', title: '删除', kind: 'UI_ACTION', requirements: [] },
]
describe('explicit navigation dependency selection', () => {
  it('selects ancestors but never siblings or descendants', () => {
    expect(selectNavigation(nodes, [], 'ui-action:1')).toEqual(['ui-action:1', 'menu:2', 'menu:1'])
    expect(selectNavigation(nodes, [], 'menu:1')).toEqual(['menu:1'])
  })
  it('computes selected descendant cancellation impact without touching hidden selections', () => {
    expect(navigationRemoval(nodes, ['menu:1','menu:2','ui-action:1','hidden:9'], 'menu:2')).toEqual(['menu:2','ui-action:1'])
  })
  it('rejects missing parents and cycles rather than creating orphan grants', () => {
    expect(() => navigationIndex(nodes.slice(1))).toThrow('缺少必要父项')
    expect(() => navigationIndex([{ ...nodes[0]!, parentKey: 'menu:2' }, nodes[1]!])).toThrow('循环依赖')
  })
  it('only marks business requirements and does not add business permissions', () => {
    const permissions = new Set<string>()
    expect(navigationRequirementsMet(nodes[2]!, permissions)).toBe(false)
    selectNavigation(nodes, [], 'ui-action:1')
    expect(permissions.size).toBe(0)
  })
  it('preserves OR groups and negation in business requirements', () => {
    const node = { ...nodes[2]!, requirements: [{ group: 1, permissionId: '9', negated: false }, { group: 1, permissionId: '10', negated: true }, { group: 2, permissionId: '11', negated: false }] }
    expect(navigationRequirementsMet(node, new Set(['9','10']))).toBe(false)
    expect(navigationRequirementsMet(node, new Set(['11']))).toBe(true)
  })
})

it('distinguishes missing metadata, direct bindings and excluded bindings', async () => {
  const { navigationRequirementReason } = await import('./navigationGrantTree')
  expect(navigationRequirementReason(nodes[3]!, new Set())).toBe('未配置业务权限关联')
  expect(navigationRequirementReason(nodes[2]!, new Set())).toContain('未绑定权限 ID 9')
  expect(navigationRequirementReason({ ...nodes[2]!, requirements: [{ group: 0, permissionId: '9', negated: true }] }, new Set(['9']))).toContain('排除权限 ID 9')
})
it('selects page and tab ancestors without selecting sibling query buttons', () => {
  const tab = { ...nodes[2]!, key: 'ui-action:tab', kind: 'TAB' as const, title: '平台用户' }
  const query = { ...nodes[2]!, parentKey: tab.key }
  const edit = { ...nodes[3]!, parentKey: tab.key }
  const tree = [nodes[0]!, nodes[1]!, tab, query, edit]
  expect(selectNavigation(tree, [], edit.key)).toEqual([edit.key,tab.key,'menu:2','menu:1'])
  expect(selectNavigation(tree, [], tab.key)).not.toContain(query.key)
})
