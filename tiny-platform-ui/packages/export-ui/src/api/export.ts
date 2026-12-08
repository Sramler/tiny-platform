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
// A task read can wait for the worker's transaction while it records progress.
const taskReadOptions = { timeout: 30_000, readTimeoutLocally: true }
export const exportApi = {
  listTasks: (platform: boolean) => request.get<ExportTask[]>(root(platform), taskReadOptions),
  getTask: (platform: boolean, taskId: string) => {
    if (!isExportTaskId(taskId)) throw new Error('Invalid task reference')
    return request.get<ExportTask>(`${root(platform)}/${taskId}`, taskReadOptions)
  },
}


/** Contract ceilings. The server applies its configured row limit and chooses delivery. */
export const nativeExportLimits = Object.freeze({
  maxTotalRows: 1_000_000,
  maxValueCells: 25_000_000,
  maxSyncRows: 100_000,
  maxSyncValueCells: 2_500_000,
  maxSheets: 4,
  maxFields: 128,
})
export interface ExportPrincipal { userId?: string | number; id?: string | number; activeScopeType?: string; activeScopeId?: string | number | null }
export interface ExportIntent { commandId: string; request: Record<string, unknown> }
export interface ExportPrepared { previewId: string; commandId: string; mode: 'SYNC' | 'ASYNC'; inputHash: string; sourceHash: string; releaseEpoch: string; expiresAt: string }
export interface ExportSubmitted { taskId: string; subjectId: string; scopeType: string; scopeId: string | null; status: string; authorityUntil: string }
const canonicalUuid = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/
export function isExportTaskId(value: unknown): value is string {
  return typeof value === 'string' && canonicalUuid.test(value)
}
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
type ExportDelivery = ExportPrepared['mode']
export type ExportResult = { mode: 'SYNC'; file: Blob } | { mode: 'ASYNC'; task: ExportSubmitted }
const exportCommandRequestTimeout = 60_000

async function prepareExport(delivery: ExportDelivery | 'AUTO', intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal) {
  assertLive(live, signal)
  if (!canonicalUuid.test(intent.commandId)) throw new Error('无效的导出命令标识')
  const expected = exportExpected(principal)
  const path = delivery === 'SYNC' ? '/export/prepare/sync' : '/export/prepare/async'
  const envelope = { commandId: intent.commandId, request: intent.request, ...expected }
  const body = delivery === 'AUTO' ? { ...envelope, delivery } : envelope
  // Preparation counts authorized rows before choosing how to deliver the file.
  const prepared = await request.post<ExportPrepared>(path, body, { signal, timeout: exportCommandRequestTimeout })
  assertLive(live, signal)
  if (!prepared || !canonicalUuid.test(prepared.previewId) || prepared.commandId !== intent.commandId || !['SYNC', 'ASYNC'].includes(prepared.mode) || (delivery !== 'AUTO' && prepared.mode !== delivery) || !/^[a-f0-9]{64}$/.test(prepared.inputHash) || !/^[a-f0-9]{64}$/.test(prepared.sourceHash) || !/^[1-9][0-9]*$/.test(prepared.releaseEpoch) || !Number.isFinite(Date.parse(prepared.expiresAt)) || Date.parse(prepared.expiresAt) <= Date.now()) throw new Error('导出预确认已失效，请重新发起')
  return { mode: prepared.mode, commit: { previewId: prepared.previewId, commandId: prepared.commandId } }
}
type ExportCommit = Pick<ExportPrepared, 'previewId' | 'commandId'>
async function commitFile(commit: ExportCommit, live: () => boolean, signal?: AbortSignal) {
  assertLive(live, signal)
  const blob = await request.post<Blob>('/export/sync', commit, { responseType: 'blob', timeout: 600_000, signal })
  assertLive(live, signal)
  return blob
}
async function commitTask(commit: ExportCommit, expected: ReturnType<typeof exportExpected>, live: () => boolean, signal?: AbortSignal) {
  assertLive(live, signal)
  const submitted = await request.post<Omit<ExportSubmitted, 'scopeId'> & { scopeId?: string | null }>(
    '/export/async', commit, { signal, timeout: exportCommandRequestTimeout },
  )
  assertLive(live, signal)
  // The JSON response omits the null tenant identifier for platform tasks.
  const scopeId = submitted?.scopeId ?? null
  if (!submitted || !isExportTaskId(submitted.taskId) || submitted.subjectId !== expected.expectedActorId || submitted.scopeType !== expected.expectedScopeType || scopeId !== expected.expectedScopeId) throw new Error('导出回执与当前身份或作用域不一致')
  return { ...submitted, scopeId }
}

export async function exportAuto(intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<ExportResult> {
  const expected = exportExpected(principal)
  const { mode, commit } = await prepareExport('AUTO', intent, principal, live, signal)
  if (mode === 'SYNC') return { mode, file: await commitFile(commit, live, signal) }
  return { mode, task: await commitTask(commit, expected, live, signal) }
}

/** Compatibility for callers that use the original mode-specific contract. */
export async function exportSync(intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<Blob> {
  const { commit } = await prepareExport('SYNC', intent, principal, live, signal)
  return commitFile(commit, live, signal)
}
export async function exportAsync(intent: ExportIntent, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<ExportSubmitted> {
  const expected = exportExpected(principal)
  const { commit } = await prepareExport('ASYNC', intent, principal, live, signal)
  return commitTask(commit, expected, live, signal)
}

/** Download is independently authorized by current native source, field/row policy and artifact manifest. */
export async function exportDownload(taskId: string, principal: ExportPrincipal | null | undefined, live: () => boolean, signal?: AbortSignal): Promise<Blob> {
  assertLive(live, signal)
  exportExpected(principal)
  if (!isExportTaskId(taskId)) throw new Error('无效的导出任务标识')
  const blob = await request.get<Blob>(`/export/task/${taskId}/download`, {
    responseType: 'blob', timeout: 300_000, signal, nativeExportDownloadErrorsLocally: true,
  })
  assertLive(live, signal)
  return blob
}
