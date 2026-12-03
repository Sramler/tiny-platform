import request, { isNativeDemoDraftRejection } from '@tiny-platform/ui-infrastructure/utils/request'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
export type RuntimeStamp = { subjectId: string; scopeType: 'TENANT' | 'PLATFORM'; scopeId: string | null; permissionsVersion: string }
export interface DemoUsageDefinition {
  usageDate: string; productCode: string; productName: string; planTier: string; region: string | null
  usageQty: number; unit: string; unitPrice: number; amount: number; currency: string; taxRate: number | null
  billable: boolean; status: string; metadata: unknown; description: string | null; priority: string | null; tags: unknown
  usageTime: string | null; qualityScore: number | null; discountPercentage: number | null; categoryPath: string | null
  departmentId: string | null; customerName: string | null; themeColor: string | null; apiKey: string | null; searchKeyword: string | null
  startDate: string | null; endDate: string | null; selectedFeatures: unknown; minValue: number | null; maxValue: number | null
  startTime: string | null; endTime: string | null; paymentMethod: string | null; notes: string | null; attachmentInfo: unknown
}
export type DemoFieldAccess = { readable: string[]; writable: string[] }
export type DemoExportUsage = Partial<DemoUsageDefinition> & { id: string; revision: string; recordTenantId: string | null; fieldAccess: DemoFieldAccess; preview: RuntimeStamp }
export type MutationReceipt = { commandId: string; resultRevision: string; affectedIds: string[] }
export type DraftVerb = 'create' | 'update'
type PreparedDraft = { previewId: string; commandId: string; verb: DraftVerb; inputHash: string; sourceHash: string; releaseEpoch: string }
export type NativeDemoWriteAttempt = {
 commandId: string; verb: DraftVerb; input: Record<string, unknown>; fingerprint: string; context: RuntimeStamp
 phase: 'preparing' | 'committing' | 'rejected' | 'unknown' | 'succeeded'; uncertain: boolean; prepared?: PreparedDraft
}
export type NativeDemoPending = { commandId: string; verb: DraftVerb; context: RuntimeStamp }
export type NativeDemoWriteSession = { attempt?: NativeDemoWriteAttempt; pending?: NativeDemoPending }
export type NativeDemoCommandResult = { commandId: string; verb: DraftVerb; status: 'APPLIED' | 'NOT_APPLIED_FINAL' | 'UNKNOWN'; mutation: MutationReceipt | null }
function pendingKey(context: RuntimeStamp, verb: DraftVerb): string {
 return `native-demo-pending:v1:${context.subjectId}:${context.scopeType}:${context.scopeId ?? '-'}:${verb}`
}
function sameOwner(left: RuntimeStamp, right: RuntimeStamp): boolean {
 return left.subjectId === right.subjectId && left.scopeType === right.scopeType && left.scopeId === right.scopeId
}
/** Only command IDs survive a refresh. A permission-version change must not hide an unresolved command. */
export function restoreNativeDemoPending(session: NativeDemoWriteSession): boolean {
 const context = nativeDemoContext()
 for (const verb of ['create', 'update'] as const) {
  const saved = sessionStorage.getItem(pendingKey(context, verb))
  if (saved !== null) { session.pending = { commandId: uuid(saved), verb, context }; return true }
 }
 return !!session.pending && sameOwner(session.pending.context, context)
}
function persistPending(attempt: NativeDemoWriteAttempt, session: NativeDemoWriteSession): void {
 if (restoreNativeDemoPending(session) && (session.pending?.commandId !== attempt.commandId || session.pending.verb !== attempt.verb)) throw new Error('已有原保存结果待确认，不能提交新命令')
 const key = pendingKey(attempt.context, attempt.verb)
 sessionStorage.setItem(key, attempt.commandId)
 if (sessionStorage.getItem(key) !== attempt.commandId) throw new Error('无法保留原命令编号，保存未发送')
 session.pending = { commandId: attempt.commandId, verb: attempt.verb, context: { ...attempt.context } }
}
function clearPending(pending: NativeDemoPending, session: NativeDemoWriteSession): void {
 const key = pendingKey(pending.context, pending.verb), saved = sessionStorage.getItem(key)
 if (saved !== null && saved !== pending.commandId) throw new Error('待确认命令编号发生变化')
 sessionStorage.removeItem(key)
 if (sessionStorage.getItem(key) !== null) throw new Error('无法清除已确认命令编号')
 if (session.pending?.commandId === pending.commandId) session.pending = undefined
}

/** Read-only server plan summary; never accepted as execution authority or request input. */
export type GenerationPlan = {
 jobId: string; commandId: string; productCode: string; expectedRows: string | number
 firstRowId: string; lastRowId: string; inputHash: string; definitionHash: string
}
export function validateGenerationPlan(raw: unknown, commandId: string, input: Record<string, unknown>): asserts raw is GenerationPlan {
 const plan = raw as GenerationPlan | null
 if (!plan || typeof plan !== 'object' || plan.commandId !== commandId || plan.productCode !== input.productCode
     || typeof plan.jobId !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(plan.jobId)
     || typeof plan.firstRowId !== 'string' || !/^[1-9][0-9]*$/.test(plan.firstRowId)
     || typeof plan.lastRowId !== 'string' || !/^[1-9][0-9]*$/.test(plan.lastRowId)
     || typeof plan.inputHash !== 'string' || !/^[0-9a-f]{64}$/.test(plan.inputHash)
     || typeof plan.definitionHash !== 'string' || !/^[0-9a-f]{64}$/.test(plan.definitionHash)) throw new Error('服务端生成计划摘要无效')
 const count = typeof plan.expectedRows === 'string' && /^[1-9][0-9]*$/.test(plan.expectedRows) ? Number(plan.expectedRows) : plan.expectedRows
 if (typeof count !== 'number' || !Number.isSafeInteger(count) || count < 1 || count > 10000
     || count !== Number(input.days) * Number(input.rowsPerDay)
     || BigInt(plan.lastRowId) > 9223372036854775807n || BigInt(plan.firstRowId) > BigInt(plan.lastRowId)
     || BigInt(plan.lastRowId) - BigInt(plan.firstRowId) + 1n !== BigInt(count)) throw new Error('服务端生成计划范围无效')
}
export type GenerationReceipt = { jobId: string; revision: string; status: 'PENDING' | 'RUNNING' | 'PUBLISHED' | 'FAILED' | 'EXPIRED'; expectedRows: number; stagedRows: number; authorityUntil: string; dispatchState?: 'READY' | 'RETRY' | 'BLOCKED'; dispatchRevision?: string; dispatchReason?: string | null; dispatchNextAt?: string | null; retryEligible?: boolean; cleanupState?: string | null; cleanupRevision?: string | null; cleanupReason?: string | null; cleanupNextAt?: string | null; privateRowsRemaining?: number | string | null; preview: RuntimeStamp }
function positive(raw: unknown): string { if (typeof raw !== 'string' || !/^[1-9][0-9]*$/.test(raw)) throw new Error('明确的字符串 ID / 修订号缺失'); return raw }
export function nativeDemoContext(): RuntimeStamp {
 const principal = useAuth().user.value
 const subjectId = principal?.userId ?? principal?.id, scopeType = principal?.activeScopeType, scope = principal?.activeScopeId ?? null
 const actor = typeof subjectId === 'string' ? positive(subjectId) : typeof subjectId === 'number' && Number.isSafeInteger(subjectId) && subjectId > 0 ? String(subjectId) : null
 const scopeId = typeof scope === 'string' ? positive(scope) : typeof scope === 'number' && Number.isSafeInteger(scope) && scope > 0 ? String(scope) : null
 if (!actor || (scopeType !== 'TENANT' && scopeType !== 'PLATFORM') || (scopeType === 'TENANT' && !scopeId) || (scopeType === 'PLATFORM' && scope !== null) || typeof principal?.permissionsVersion !== 'string' || !principal.permissionsVersion) throw new Error('当前身份、作用域或授权版本不完整')
 return { subjectId: actor, scopeType, scopeId, permissionsVersion: principal.permissionsVersion }
}
export function nativeDemoContextUnchanged(held: RuntimeStamp): void { if (JSON.stringify(held) !== JSON.stringify(nativeDemoContext())) throw new Error('身份、作用域或授权版本已变化，请重新读取对象') }
function uuid(value: string) { if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value)) throw new Error('明确的命令 UUID 缺失'); return value }
function row(value: any, preview: RuntimeStamp): DemoExportUsage { if (!value || !value.definition || typeof value.definition !== 'object') throw new Error('完整对象定义缺失'); const fieldAccess = value.fieldAccess; if (!fieldAccess || !Array.isArray(fieldAccess.readable) || !Array.isArray(fieldAccess.writable) || ![...fieldAccess.readable,...fieldAccess.writable].every(key => typeof key === 'string')) throw new Error('对象字段访问能力缺失'); return { ...value.definition, fieldAccess, id: positive(value.id), revision: positive(value.revision), recordTenantId: preview.scopeType === 'TENANT' ? preview.scopeId : null, preview } }
async function held<T>(preview: RuntimeStamp, action: () => Promise<T>): Promise<T> { nativeDemoContextUnchanged(preview); const result = await action(); nativeDemoContextUnchanged(preview); return result }
export async function demoExportUsageList(params: { purpose?: 'edit' | 'view'; current?: number; pageSize?: number; productCode?: string; status?: string; startDate?: string; endDate?: string }) {
 if (Object.keys(params).some(key => !['purpose', 'current', 'pageSize', 'productCode', 'status', 'startDate', 'endDate'].includes(key))) throw new Error('不接受旧作用域选择或未知查询字段')
 const preview = nativeDemoContext(), query = { page: (params.current ?? 1) - 1, size: params.pageSize ?? 10, ...(params.productCode ? { productCode: params.productCode } : {}), ...(params.status ? { status: params.status } : {}), ...(params.startDate ? { startDate: params.startDate } : {}), ...(params.endDate ? { endDate: params.endDate } : {}) }
 const result: any = await held(preview, () => request.get(params.purpose === 'edit' ? '/demo/export-usage/edit-candidates' : '/demo/export-usage', { params: query }))
 const total = typeof result.total === 'string' && /^(0|[1-9]\d*)$/.test(result.total) ? Number(result.total) : result.total
 if (!Number.isSafeInteger(total) || total < 0 || !Array.isArray(result.rows)) throw new Error('受控分页结果无效')
 return { records: result.rows.map((value: any) => row(value, preview)), total }
}
export async function getDemoExportUsage(id: string) { const preview = nativeDemoContext(); return row(await held(preview, () => request.get(`/demo/export-usage/${positive(id)}`)), preview) }
export async function getDemoExportUsageForEdit(id: string) { const preview = nativeDemoContext(); return row(await held(preview, () => request.get(`/demo/export-usage/${positive(id)}/edit`)), preview) }
async function preparedWrite(verb: 'create' | 'update' | 'delete' | 'clear', commandId: string, input: Record<string, unknown>, preview: RuntimeStamp): Promise<any> {
 uuid(commandId); nativeDemoContextUnchanged(preview)
 const prepared: any = await held(preview, () => request.post(`/demo/export-usage/prepare/${verb}`, { commandId, input, expectedActorId: preview.subjectId, expectedScopeType: preview.scopeType, expectedScopeId: preview.scopeId }))
 if (prepared.commandId !== commandId || prepared.verb !== verb || typeof prepared.previewId !== 'string' || typeof prepared.inputHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.inputHash) || typeof prepared.sourceHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.sourceHash) || typeof prepared.releaseEpoch !== 'string' || !/^[1-9]\d*$/.test(prepared.releaseEpoch)) throw new Error('必须使用服务端固定的授权与输入预览')
 uuid(prepared.previewId)

 return held(preview, () => request.post(`/demo/export-usage/commit/${verb}`, { commandId, previewId: prepared.previewId }))
}
function draftFingerprint(input: Record<string, unknown>): string {
 const canonical = (value: any): any => Array.isArray(value) ? value.map(canonical) : value !== null && typeof value === 'object'
   ? Object.fromEntries(Object.keys(value).sort().map(key => [key, canonical(value[key])])) : value
 return JSON.stringify(canonical(input))
}
export function nativeDemoWriteUnresolved(session: NativeDemoWriteSession): boolean {
 return !!session.pending || !!session.attempt && ['preparing', 'committing', 'unknown'].includes(session.attempt.phase)
}
async function submitDraft(verb: DraftVerb, commandId: string, input: Record<string, unknown>, preview: RuntimeStamp, session: NativeDemoWriteSession): Promise<MutationReceipt> {
 uuid(commandId); nativeDemoContextUnchanged(preview)
 const fingerprint = draftFingerprint(input), prior = session.attempt
 if (prior && ['preparing','committing'].includes(prior.phase)) throw new Error('原保存正在处理，请等待结果')
 if (prior?.phase === 'unknown' || restoreNativeDemoPending(session)) throw new Error('原保存结果尚未确认，请先检查结果，不能提交修改后的草稿')
 if (prior?.phase === 'succeeded') throw new Error('原提交已成功，请重新读取或明确新建另一条记录')
 // A manual save after a definite failure starts a fresh preparation, even for unchanged content.
 // Unknown outcomes above only use the read-only result query, never replay a write.
 session.attempt = { commandId: prior ? crypto.randomUUID() : commandId, verb, input: JSON.parse(fingerprint), fingerprint, context: { ...preview }, phase: 'rejected', uncertain: false }
 return executeDraft(session.attempt!, session)
}
async function executeDraft(attempt: NativeDemoWriteAttempt, session: NativeDemoWriteSession): Promise<MutationReceipt> {
 nativeDemoContextUnchanged(attempt.context)
 const config = { nativeDemoDraftErrorsLocally: true }
 if (!attempt.prepared) {
  attempt.phase = 'preparing'
  try {
   const prepared: any = await request.post(`/demo/export-usage/prepare/${attempt.verb}`, { commandId: attempt.commandId, input: attempt.input, expectedActorId: attempt.context.subjectId, expectedScopeType: attempt.context.scopeType, expectedScopeId: attempt.context.scopeId }, config)
   nativeDemoContextUnchanged(attempt.context)
   if (prepared?.commandId !== attempt.commandId || prepared.verb !== attempt.verb || typeof prepared.previewId !== 'string'
     || typeof prepared.inputHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.inputHash)
     || typeof prepared.sourceHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.sourceHash)
     || typeof prepared.releaseEpoch !== 'string' || !/^[1-9]\d*$/.test(prepared.releaseEpoch)) throw new Error('必须使用服务端固定的授权与输入预览')
   uuid(prepared.previewId); attempt.prepared = { ...prepared }
  } catch (error) { attempt.phase = 'rejected'; throw error } // No commit was sent; preparation alone changes no business row.
 }
 const prepared = attempt.prepared
 if (!prepared) { attempt.phase = 'rejected'; throw new Error('原提交缺少固定预览') }
 const url = `/demo/export-usage/commit/${attempt.verb}`
 nativeDemoContextUnchanged(attempt.context)
 try { persistPending(attempt, session) } catch (error) { attempt.phase = 'rejected'; throw error }
 attempt.phase = 'committing'
 try {
  const result: any = await request.post(url, { commandId: attempt.commandId, previewId: prepared.previewId }, config)
  // A successful HTTP response followed by a local context failure is still an uncertain business outcome.
  nativeDemoContextUnchanged(attempt.context)
  const receipt = result?.mutation
  const expectedRevision = attempt.verb === 'create' ? '1' : (BigInt(String(attempt.input.expectedRevision)) + 1n).toString()
  if (!receipt || result.generation || receipt.commandId !== attempt.commandId || typeof receipt.resultRevision !== 'string'
    || receipt.resultRevision !== expectedRevision || !Array.isArray(receipt.affectedIds) || receipt.affectedIds.length !== 1
    || receipt.affectedIds.some((id: unknown) => typeof id !== 'string' || !/^[1-9]\d*$/.test(id))
    || attempt.verb === 'update' && receipt.affectedIds[0] !== attempt.input.id) throw new Error('原子写入回执缺失或与原命令不一致，保存结果待确认')
  clearPending({ commandId: attempt.commandId, verb: attempt.verb, context: attempt.context }, session)
  attempt.phase = 'succeeded'; return receipt
 } catch (error) {
  if (!attempt.uncertain && isNativeDemoDraftRejection(error, url)) {
   try { clearPending({ commandId: attempt.commandId, verb: attempt.verb, context: attempt.context }, session); attempt.phase = 'rejected' }
   catch { attempt.uncertain = true; attempt.phase = 'unknown' }
  }
  else { attempt.uncertain = true; attempt.phase = 'unknown' }
  throw error
 }
}
/** A read only: refreshing or checking a lost response must never replay prepare or commit. */
export async function checkNativeDemoWriteResult(session: NativeDemoWriteSession): Promise<NativeDemoCommandResult> {
 const context = nativeDemoContext()
 restoreNativeDemoPending(session)
 const pending = session.pending
 if (!pending || !sameOwner(pending.context, context)) throw new Error('没有当前身份与作用域下可确认的原提交')
 const result: any = await held(context, () => request.get(`/demo/export-usage/commands/${pending.verb}/${uuid(pending.commandId)}/result`, { nativeDemoResultErrorsLocally: true }))
 if (result?.commandId !== pending.commandId || result?.verb !== pending.verb || !['APPLIED','NOT_APPLIED_FINAL','UNKNOWN'].includes(result?.status)) throw new Error('原保存结果响应不匹配')
 if (result.status === 'APPLIED') {
  const receipt = result.mutation
  if (!receipt || receipt.commandId !== pending.commandId || typeof receipt.resultRevision !== 'string' || !/^[1-9]\d*$/.test(receipt.resultRevision)
    || !Array.isArray(receipt.affectedIds) || receipt.affectedIds.length !== 1 || typeof receipt.affectedIds[0] !== 'string' || !/^[1-9]\d*$/.test(receipt.affectedIds[0])) throw new Error('原保存回执无效')
  const attempt = session.attempt
  if (pending.verb === 'create' && receipt.resultRevision !== '1') throw new Error('原新增回执的初始修订不一致')
  if (pending.verb === 'update' && (receipt.resultRevision === '1'
    || (attempt?.commandId === pending.commandId && (receipt.affectedIds[0] !== attempt.input.id
      || receipt.resultRevision !== (BigInt(String(attempt.input.expectedRevision)) + 1n).toString())))) {
   throw new Error('原编辑回执与草稿命令不一致')
  }
 } else if (result.mutation != null) throw new Error('未确认结果不能包含成功回执')
 if (result.status !== 'UNKNOWN') {
  clearPending(pending, session)
  if (session.attempt?.commandId === pending.commandId) session.attempt.phase = result.status === 'APPLIED' ? 'succeeded' : 'rejected'
 }
 return result as NativeDemoCommandResult
}
export async function createDemoExportUsage(data: { commandId: string; definition: DemoUsageDefinition }, preview: RuntimeStamp, session: NativeDemoWriteSession = {}): Promise<MutationReceipt> { return submitDraft('create', data.commandId, { definition: data.definition }, preview, session) }
export async function updateDemoExportUsage(id: string, data: { commandId: string; expectedRevision: string; definition: Partial<DemoUsageDefinition> }, preview: RuntimeStamp, session: NativeDemoWriteSession = {}): Promise<MutationReceipt> { return submitDraft('update', data.commandId, { id: positive(id), expectedRevision: positive(data.expectedRevision), definition: data.definition }, preview, session) }
export async function deleteDemoExportUsage(record: DemoExportUsage, commandId: string): Promise<MutationReceipt> { const result = await preparedWrite('delete', commandId, { targets: [{ id: positive(record.id), revision: positive(record.revision) }] }, record.preview); if (!result.mutation || result.generation) throw new Error('原子删除回执缺失'); return result.mutation }
export async function clearDemoExportUsage(targets: DemoExportUsage[], commandId: string): Promise<MutationReceipt> { if (!targets.length || targets.length > 64 || new Set(targets.map(row => row.id)).size !== targets.length) throw new Error('仅允许 1–64 个明确对象'); const preview = targets[0]!.preview; targets.forEach(row => nativeDemoContextUnchanged(row.preview)); const result = await preparedWrite('clear', commandId, { targets: targets.map(row => ({ id: positive(row.id), revision: positive(row.revision) })) }, preview); if (!result.mutation || result.generation) throw new Error('原子清理回执缺失'); return result.mutation }

export async function getDemoUsageGenerationStatus(receipt: GenerationReceipt): Promise<GenerationReceipt> { const result: any = await held(receipt.preview, () => request.get(`/demo/export-usage/generate/${uuid(receipt.jobId)}`)); if (result.jobId !== receipt.jobId) throw new Error('生成回执对象不匹配'); return { ...result, preview: receipt.preview } }

export async function retryDemoUsageGeneration(receipt: GenerationReceipt, commandId: string): Promise<void> {
 uuid(commandId)
 if (!receipt.retryEligible || receipt.status !== 'PENDING' || receipt.dispatchState !== 'BLOCKED' || typeof receipt.dispatchRevision !== 'string' || !/^(0|[1-9][0-9]*)$/.test(receipt.dispatchRevision)) throw new Error('请重新读取可恢复的原生成任务')
 const result: any = await held(receipt.preview, () => request.post(`/demo/export-usage/generate/${uuid(receipt.jobId)}/retry`, {commandId,expectedGenerationRevision:positive(receipt.revision),expectedDispatchRevision:receipt.dispatchRevision}, {nativeDemoDraftErrorsLocally:true}))
 if (result?.commandId !== commandId || result.jobId !== receipt.jobId || result.generationRevision !== receipt.revision || result.dispatchState !== 'READY' || result.dispatchRevision !== (BigInt(receipt.dispatchRevision)+1n).toString()) throw new Error('恢复结果尚未确认，请只读刷新原任务')
}

export type GenerationRetryDraft = { commandId: string; receipt: GenerationReceipt; phase: 'ready' | 'submitting' | 'verification' | 'unknown' | 'rejected' | 'succeeded' }
export async function submitGenerationRetry(draft: GenerationRetryDraft): Promise<void> {
 if (!['ready','verification'].includes(draft.phase)) throw new Error('原恢复请求尚未确认，不能重复提交')
 draft.phase = 'submitting'
 try { await retryDemoUsageGeneration(draft.receipt,draft.commandId); draft.phase = 'succeeded' }
 catch (error) { draft.phase = isOperationVerificationRequired(error) ? 'verification' : isNativeDemoDraftRejection(error, `/demo/export-usage/generate/${draft.receipt.jobId}/retry`) ? 'rejected' : 'unknown'; throw error }
}
