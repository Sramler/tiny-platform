import type { ChainNode } from './chainGraph'

/** Presentation only: never evaluate business conditions in the browser. */
export function branchLabel(source: ChainNode, target: string): string | undefined {
  if (source.nodeType !== 'GATEWAY') return undefined
  let config: any
  try { config = JSON.parse(source.controlConfig || '{}') } catch { return '网关配置无效' }
  if (!config || typeof config !== 'object') return '网关配置无效'
  const branches = Array.isArray(config.branches) ? config.branches : []
  const branch = branches.find((item: any) => item?.target === target)
  if (branch && config.defaultTarget === target) return '分支配置冲突'
  if (config.defaultTarget === target) return '默认分支（其他条件均未命中）'
  if (!branch) return '未配置分支条件'
  const parts: string[] = []
  if (branch.status) parts.push(({ SUCCESS: '执行成功', FAILED: '执行失败' } as Record<string,string>)[branch.status] || `状态 ${branch.status}`)
  if (Array.isArray(branch.path) && branch.path.length) {
    const op = ({ EQ: '=', NE: '≠', GT: '>', GE: '≥', LT: '<', LE: '≤' } as Record<string,string>)[branch.operator]
    if (!op) return '分支运算符无效'
    parts.push(`结果.${branch.path.join('.')} ${op} ${JSON.stringify(branch.value)}`)
  }
  return parts.length ? `优先级 ${branch.priority}：${parts.join(' 且 ')}` : '未配置分支条件'
}
