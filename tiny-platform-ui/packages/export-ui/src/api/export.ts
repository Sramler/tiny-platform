import request from '@tiny-platform/ui-infrastructure/utils/request'

export interface ExportTask {
  id: string
  taskId: string
  tenantId: string | null
  recordedRequester: string
  status: string
  progress?: number | null
  totalRows?: string | null
  processedRows?: string | null
  sheetCount?: number | null
  expireAt?: string | null
  createdAt?: string | null
  updatedAt?: string | null
  dispatchReason?: string | null
  dispatchNextAt?: string | null
  retentionReason?: string | null
  retentionNextAt?: string | null
}

function root(platform: boolean) {
  if (typeof platform !== 'boolean') throw new Error('Explicit task query scope required')
  return platform ? '/platform/export/tasks' : '/sys/export/tasks'
}
export const exportApi = {
  listTasks: (platform: boolean) => request.get<ExportTask[]>(root(platform)),
  getTask: (platform: boolean, taskId: string) => {
    if (typeof taskId !== 'string' || !canonicalUuid.test(taskId)) throw new Error('Invalid task reference')
    return request.get<ExportTask>(`${root(platform)}/${taskId}`)
  },
}


export const nativeExportLimits = Object.freeze({ maxTotalRows: 10_000, maxValueCells: 250_000, maxSheets: 4, maxFields: 128 })
export interface ExportPrincipal { userId?: string | number; id?: string | number; activeScopeType?: string; activeScopeId?: string | number | null }
export interface ExportIntent { commandId: string; request: Record<string, unknown> }
export interface ExportPrepared { previewId: string; commandId: string; mode: 'SYNC' | 'ASYNC'; inputHash: string; sourceHash: string; releaseEpoch: string; expiresAt: string }
export interface ExportSubmitted { taskId: string; subjectId: string; scopeType: string; scopeId: string | null; status: string; authorityUntil: string }
const canonicalUuid = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/
function positiveId(value: unknown): string {
  if (typeof value === 'number' && (!Number.isSafeInteger(value) || value <= 0)) throw new Error('身份标识不完整，请重新加载')
  const text = typeof value === 'number' ? String(value) : value
  if (typeof text !== 'string' || !/^[1-9][0-9]*$/.test(text) || BigInt(text) > 9223372036854775807n) throw new Error('身份标识不完整，请重新加载')
  return text
}
export function exportExpected(principal: ExportPrincipal | null | undefined) {
  const expectedActorId = positiveId(principal?.userId ?? principal?.id)
  const expectedScopeType = principal?.activeScopeType
  if (expectedScopeType !== 'PLATFORM' && expectedScopeType !== 'TENANT') throw new Error('请选择有效作用域')
  if (expectedScopeType === 'PLATFORM' && principal?.activeScopeId != null) throw new Error('平台作用域不能包含租户标识')
  return { expectedActorId, expectedScopeType, expectedScopeId: expectedScopeType === 'PLATFORM' ? null : positiveId(principal?.activeScopeId) }
}
function assertLive(live: () => boolean, signal?: AbortSignal) {
  if (!live() || signal?.aborted) throw new Error('身份或作用域已变化，请重新发起导出')
}
async function prepareExport(mode: 'sync' | 'async', intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal) {
  assertLive(live, signal)
  if (!canonicalUuid.test(intent.commandId)) throw new Error('无效的导出命令标识')
  const expected = exportExpected(principal)
  const prepared = await request.post<ExportPrepared>(`/export/prepare/${mode}`, { ...intent, ...expected }, { signal })
  assertLive(live, signal)
  if (!prepared || !canonicalUuid.test(prepared.previewId) || prepared.commandId !== intent.commandId || prepared.mode !== mode.toUpperCase() || !/^[a-f0-9]{64}$/.test(prepared.inputHash) || !/^[a-f0-9]{64}$/.test(prepared.sourceHash) || !/^[1-9][0-9]*$/.test(prepared.releaseEpoch) || !Number.isFinite(Date.parse(prepared.expiresAt)) || Date.parse(prepared.expiresAt) <= Date.now()) throw new Error('导出预确认已失效，请重新发起')
  return { previewId: prepared.previewId, commandId: prepared.commandId }
}
/** Preparation is not retried automatically: only the server binds the original identity, release and immutable request. */
export async function exportSync(intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<Blob> {
  const commit = await prepareExport('sync', intent, principal, live, signal)
  assertLive(live, signal)
  const blob = await request.post<Blob>('/export/sync', commit, { responseType: 'blob', timeout: 300_000, signal })
  assertLive(live, signal)
  return blob
}
export async function exportAsync(intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<ExportSubmitted> {
  const expected = exportExpected(principal)
  const commit = await prepareExport('async', intent, principal, live, signal)
  assertLive(live, signal)
  const submitted = await request.post<ExportSubmitted>('/export/async', commit, { signal })
  assertLive(live, signal)
  if (!submitted || !canonicalUuid.test(submitted.taskId) || submitted.subjectId !== expected.expectedActorId || submitted.scopeType !== expected.expectedScopeType || submitted.scopeId !== expected.expectedScopeId) throw new Error('导出回执与当前身份或作用域不一致')
  return submitted
}

/** Download is independently authorized by current native source, field/row policy and artifact manifest. */
export async function exportDownload(taskId: string, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<Blob> {
  assertLive(live, signal)
  exportExpected(principal)
  if (!canonicalUuid.test(taskId)) throw new Error('无效的导出任务标识')
  const blob = await request.get<Blob>(`/export/task/${taskId}/download`, { responseType: 'blob', timeout: 300_000, signal })
  assertLive(live, signal)
  return blob
}
