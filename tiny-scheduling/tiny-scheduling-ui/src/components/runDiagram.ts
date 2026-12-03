import type { ChainEdge } from './chainGraph'
import { START_ID, END_ID } from './chainFlow'

export function latestNodeRecords(records: any[]) {
  const latest = new Map<string, any>()
  for (const record of records) {
    const old = latest.get(record.nodeCode)
    if (!old || BigInt(record.id) > BigInt(old.id)) latest.set(record.nodeCode, record)
  }
  return [...latest.values()]
}

export function runtimeEdges(edges: ChainEdge[], records: any[]) {
  const nodes = new Map(latestNodeRecords(records).map(record => [record.nodeCode, record]))
  return Object.fromEntries(edges.map(edge => {
    const source = nodes.get(edge.fromNodeCode), target = nodes.get(edge.toNodeCode)
    let state = 'PENDING'
    if (source?.nodeType === 'GATEWAY' && source.status === 'SUCCESS') {
      let result: any = {}
      try { result = JSON.parse(source.result || '{}') } catch { /* No evidence: do not highlight. */ }
      state = result.selectedTarget ? result.selectedTarget === edge.toNodeCode ? 'ACTIVE' : 'SKIPPED' : 'PENDING'
    } else if (source?.status === 'SKIPPED' || target?.status === 'SKIPPED') state = 'SKIPPED'
    else if (edge.fromNodeCode === START_ID && ['RUNNING','SUCCESS','FAILED'].includes(target?.status)) state = 'ACTIVE'
    else if (edge.toNodeCode === END_ID && source?.status === 'SUCCESS') state = 'ACTIVE'
    else if (['SUCCESS', 'FAILED'].includes(source?.status) && ['RUNNING', 'SUCCESS', 'FAILED'].includes(target?.status)) state = 'ACTIVE'
    return [`${edge.fromNodeCode}->${edge.toNodeCode}`, state]
  }))
}

/** Instance elapsed time includes queue and asynchronous waiting, not CPU execution time. */
export function instanceElapsed(record: any) {
  const start = Date.parse(record?.createdAt)
  const end = ['PENDING','RUNNING','RESERVED','PAUSED'].includes(record?.status) ? Date.now() : Date.parse(record?.updatedAt)
  return Number.isFinite(start) && Number.isFinite(end) ? `${Math.max(0, (end-start)/1000).toFixed(1)}s` : '—'
}
