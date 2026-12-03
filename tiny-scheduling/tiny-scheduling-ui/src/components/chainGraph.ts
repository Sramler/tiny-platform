export interface ChainNode {
  nodeCode: string; taskId: string | number | null; name?: string; overrideParams?: string;
  nodeType?: 'TASK'|'SUBCHAIN'|'GATEWAY'|'JOIN'; childVersionId?: string|number|null; controlConfig?: string;
  meta?: string; timeoutSec?: number; maxRetry?: number; parallelGroup?: string;
}
export interface ChainEdge { fromNodeCode: string; toNodeCode: string; condition?: string }
/** Control boundaries are derived from the executable CHAIN, never persisted as task IDs. */
export function chainBoundaries(nodes: ChainNode[], edges: ChainEdge[]) {
  layoutGraph(nodes.map(n=>n.nodeCode), edges)
  return {
    entries: nodes.filter(n=>!edges.some(e=>e.toNodeCode===n.nodeCode)).map(n=>n.nodeCode),
    exits: nodes.filter(n=>!edges.some(e=>e.fromNodeCode===n.nodeCode)).map(n=>n.nodeCode),
  }
}
export function canConnect(nodes: string[], edges: ChainEdge[], from: string, to: string) {
  if (from===to || !nodes.includes(from) || !nodes.includes(to) || edges.some(e=>e.fromNodeCode===from && e.toNodeCode===to)) return false
  const visited=new Set<string>(), pending=[to]
  while(pending.length) {
    const current=pending.pop()!
    if(current===from) return false
    if(visited.has(current)) continue
    visited.add(current)
    edges.filter(e=>e.fromNodeCode===current).forEach(e=>pending.push(e.toNodeCode))
  }
  return true
}
export function layoutGraph(nodes: string[], edges: ChainEdge[]) {
  if(new Set(nodes).size!==nodes.length || edges.some(e=>!nodes.includes(e.fromNodeCode)||!nodes.includes(e.toNodeCode)))throw Error('任务链存在重复节点或无效依赖')
  const levels=new Map(nodes.map(n=>[n,0])), degree=new Map(nodes.map(n=>[n,0]))
  edges.forEach(e=>degree.set(e.toNodeCode,(degree.get(e.toNodeCode)||0)+1))
  const queue=nodes.filter(n=>degree.get(n)===0), order:string[]=[]
  while(queue.length) {
    const n=queue.shift()!; order.push(n)
    edges.filter(e=>e.fromNodeCode===n).forEach(e=>{
      levels.set(e.toNodeCode,Math.max(levels.get(e.toNodeCode)||0,(levels.get(n)||0)+1))
      degree.set(e.toNodeCode,degree.get(e.toNodeCode)!-1)
      if(degree.get(e.toNodeCode)===0) queue.push(e.toNodeCode)
    })
  }
  if(order.length!==nodes.length) throw Error('任务链存在环或无效依赖')
  const rows=new Map<number,number>()
  return Object.fromEntries(order.map(n=>{
    const level=levels.get(n)!,row=rows.get(level)||0; rows.set(level,row+1)
    return [n,{x:60+level*300,y:60+row*160}]
  }))
}
