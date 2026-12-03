import { chainBoundaries, layoutGraph, type ChainNode, type ChainEdge } from './chainGraph'

export const START_ID = '__chain_start__'
export const END_ID = '__chain_end__'
export interface FlowPoint { x: number; y: number }
export interface ChainControlFlow {
  version: 1
  start: FlowPoint
  end: FlowPoint | null
  edges: ChainEdge[]
}

/** Upgrade legacy graphs once on load; explicit empty edge lists must stay empty. */
export function initialControlFlow(nodes: ChainNode[], edges: ChainEdge[], saved?: ChainControlFlow,
  positions?: { start?: FlowPoint; end?: FlowPoint }): ChainControlFlow {
  if (saved) return { ...saved, start: { ...saved.start }, end: saved.end ? { ...saved.end } : null, edges: saved.edges.map(e => ({ ...e })) }
  const { entries, exits } = chainBoundaries(nodes, edges)
  return {
    version: 1, start: positions?.start || { x: -60, y: 92 },
    end: nodes.length ? positions?.end || { x: 680, y: 92 } : null,
    edges: [
      ...entries.map(toNodeCode => ({ fromNodeCode: START_ID, toNodeCode })),
      ...exits.map(fromNodeCode => ({ fromNodeCode, toNodeCode: END_ID })),
    ],
  }
}

/** Same contract as the server publication guard. Drafts may be incomplete, not cyclic. */
export function validateControlFlow(nodes: ChainNode[], edges: ChainEdge[], flow: ChainControlFlow, publish: boolean) {
  if (flow.version !== 1 || !flow.start || !Array.isArray(flow.edges)) throw Error('起止编排格式无效')
  if (nodes.some(n => n.nodeCode === START_ID || n.nodeCode === END_ID)) throw Error('任务编码与控制节点冲突')
  for (const point of [flow.start, flow.end]) {
    if (point && (!Number.isFinite(point.x) || !Number.isFinite(point.y))) throw Error('控制节点坐标无效')
  }
  if (flow.edges.some(e => e.fromNodeCode !== START_ID && e.toNodeCode !== END_ID)) throw Error('控制连线必须连接开始或结束')
  const codes = [START_ID, ...nodes.map(n => n.nodeCode), ...(flow.end ? [END_ID] : [])]
  const all = [...edges, ...flow.edges]
  const missing = all.find(e => !codes.includes(e.fromNodeCode) || !codes.includes(e.toNodeCode))
  if (missing) throw Error(`编排存在悬空连线：${missing.fromNodeCode} → ${missing.toNodeCode}，请在节点管理或依赖关系中核对版本数据`)
  if (all.some(e => e.toNodeCode === START_ID || e.fromNodeCode === END_ID)) throw Error('开始不能有入线，结束不能有出线')
  if (new Set(all.map(e => JSON.stringify([e.fromNodeCode, e.toNodeCode]))).size !== all.length) throw Error('存在重复连线')
  layoutGraph(codes, all)
  if (!publish) return
  if (!flow.end || !nodes.length) throw Error('发布需要结束节点及至少一个任务')
  const visit = (start: string, reverse: boolean) => {
    const seen = new Set<string>(), pending = [start]
    while (pending.length) {
      const id = pending.pop()!
      if (seen.has(id)) continue
      seen.add(id)
      for (const edge of all) if ((reverse ? edge.toNodeCode : edge.fromNodeCode) === id) pending.push(reverse ? edge.fromNodeCode : edge.toNodeCode)
    }
    return seen
  }
  const forward = visit(START_ID, false), backward = visit(END_ID, true)
  if (codes.some(id => !forward.has(id) || !backward.has(id))) throw Error('所有任务必须处于开始到结束的有效路径中')
}
