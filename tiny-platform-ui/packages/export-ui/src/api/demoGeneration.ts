import request, { isNativeDemoDraftRejection } from '@tiny-platform/ui-infrastructure/utils/request'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { generationReadOptions, generationReceipt, generationWriteOptions, nativeDemoContext, nativeDemoContextUnchanged, validateGenerationPlan, type GenerationPlan, type GenerationReceipt, type RuntimeStamp } from './demoExportUsage'
export type GenerationInput = { firstDate: string; days: number; rowsPerDay: number; productCode?: string; targetRows?: number | null; clearExisting?: boolean }
export type GenerationReservation = { plan: GenerationPlan; status: 'RESERVED'|'CANCELLED'|'EXPIRED'|'SUBMITTED'; expiresAt: string; sourceHash: string; releaseEpoch: string; preparation?: Omit<GenerationPreparation,'context'>|null }
export type GenerationPreparation = { previewId: string; commandId: string; verb: 'generate'; inputHash: string; sourceHash: string; releaseEpoch: string; expiresAt: string; generationPlan: GenerationPlan; context: RuntimeStamp }
export type GenerationSubmission = {
 commandId: string; input: GenerationInput; expiresAt: string; owner: RuntimeStamp
 phase: 'draft'|'reserving'|'reserve-verification'|'reserve-unknown'|'reserved'|'preparing'|'prepare-verification'|'prepare-unknown'|'prepared'|'committing'|'commit-verification'|'commit-unknown'|'submitted'|'cancelling'|'cancel-unknown'|'cancelled'|'expired'
 reservation?: GenerationReservation; prepared?: GenerationPreparation; preparingContext?: RuntimeStamp; receipt?: GenerationReceipt
 continueSubmission?: boolean
}
const base='/demo/export-usage'
function storageKey(context:RuntimeStamp){return `native-demo-generation:v1:${context.subjectId}:${context.scopeType}:${context.scopeId??'-'}`}
export function persistGenerationSubmission(session:GenerationSubmission){const value=JSON.stringify(session);sessionStorage.setItem(storageKey(session.owner),value);if(sessionStorage.getItem(storageKey(session.owner))!==value)throw new Error('无法保留原生成命令，未发送新请求')}
export function restoreGenerationSubmission():GenerationSubmission|null {
 const context=nativeDemoContext(), value=sessionStorage.getItem(storageKey(context));if(!value)return null
 const session=JSON.parse(value) as GenerationSubmission;owner(session);command(session.commandId);validInput(session.input);deadline(session.expiresAt)
 const unknown:Record<string,GenerationSubmission['phase']>={reserving:'reserve-unknown',preparing:'prepare-unknown',committing:'commit-unknown',cancelling:'cancel-unknown'}
 if(unknown[session.phase])session.phase=unknown[session.phase]!
 if(!['draft','reserve-verification','reserve-unknown','reserved','prepare-verification','prepare-unknown','prepared','commit-verification','commit-unknown','submitted','cancel-unknown','cancelled','expired'].includes(session.phase))throw new Error('原计划状态无效，请核对原命令')
 return session
}
export function generationFinished(session: GenerationSubmission): boolean {
 return session.phase === 'cancelled' || session.phase === 'expired'
   || (session.phase === 'submitted' && ['PUBLISHED', 'FAILED', 'EXPIRED'].includes(session.receipt?.status ?? ''))
}
export function discardGenerationSubmission(session:GenerationSubmission){owner(session);if(session.phase !== 'draft' && !generationFinished(session))throw new Error('当前生成请求尚未结束');sessionStorage.removeItem(storageKey(session.owner))}
function samePlan(left:GenerationPlan,right:GenerationPlan){return ['jobId','commandId','productCode','firstRowId','lastRowId','inputHash','definitionHash'].every(k=>(left as any)[k]===(right as any)[k])&&Number(left.expectedRows)===Number(right.expectedRows)}
function command(value:string){if(!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value))throw new Error('原命令编号无效');return value}
function owner(session:GenerationSubmission){const current=nativeDemoContext();if(current.subjectId!==session.owner.subjectId||current.scopeType!==session.owner.scopeType||current.scopeId!==session.owner.scopeId)throw new Error('身份或作用域已变化，不能操作原计划');return current}
function expected(context:RuntimeStamp){return {expectedActorId:context.subjectId,expectedScopeType:context.scopeType,expectedScopeId:context.scopeId}}
function deadline(value:string){const result=Date.parse(value);if(typeof value!=='string'||!Number.isFinite(result))throw new Error('计划期限无效');return result}
function active(session:GenerationSubmission){if(deadline(session.reservation?.expiresAt??session.expiresAt)<=Date.now()){session.phase='expired';persistGenerationSubmission(session);throw new Error('原计划已到期，不能续期或重新执行')}}
export function generationRowCount(input: GenerationInput): number {
 return input.targetRows || input.days * input.rowsPerDay
}
function validInput(input: GenerationInput) {
 if (!/^\d{4}-\d{2}-\d{2}$/.test(input.firstDate)) throw new Error('请选择有效的起始日期')
 if (input.productCode !== undefined && (!input.productCode?.trim() || input.productCode.length > 64)) throw new Error('原计划产品编码无效')
 if (!Number.isSafeInteger(input.days) || input.days < 1 || input.days > 366) throw new Error('生成天数应为 1 至 366 的整数')
 if (!Number.isSafeInteger(input.rowsPerDay) || input.rowsPerDay < 1 || input.rowsPerDay > 10000) throw new Error('每天生成行数应为 1 至 10,000 的整数')
 if (input.targetRows != null && (!Number.isSafeInteger(input.targetRows) || input.targetRows < 0)) throw new Error('目标总行数应为非负整数')
 if (generationRowCount(input) > 100000) throw new Error('本次生成总量最多为 100,000 条，请调整目标总行数或每天生成行数')
}
export function newGenerationSubmission(input:GenerationInput,expiresAt:string):GenerationSubmission {if(deadline(expiresAt)<=Date.now())throw new Error('生成请求已过期');return {commandId:crypto.randomUUID(),input:{...input},expiresAt:new Date(expiresAt).toISOString(),owner:nativeDemoContext(),phase:'draft'}}
function failedWrite(session: GenerationSubmission, stage: 'reserve'|'prepare'|'commit', error: unknown) {
 if (isOperationVerificationRequired(error)) {
  session.continueSubmission = false
  session.phase = `${stage}-verification`
  return
 }
 const status = (error as { response?: { status?: number } })?.response?.status
 if ((status === 400 || status === 403) && isNativeDemoDraftRejection(error, `${base}/${stage}/generate`)) {
  session.continueSubmission = false
  session.phase = stage === 'commit' ? 'prepared' : session.reservation ? 'reserved' : 'draft'
  return
 }
 session.phase = `${stage}-unknown`
}
function reservation(raw:any,session:GenerationSubmission):GenerationReservation {
 validateGenerationPlan(raw?.plan,session.commandId,session.input)
 const original = session.prepared?.generationPlan ?? session.reservation?.plan
 const directPrepare = !session.reservation && !!session.preparingContext
 const expiresAt = deadline(raw.expiresAt)
 if(!['RESERVED','CANCELLED','EXPIRED','SUBMITTED'].includes(raw.status)||typeof raw.sourceHash!=='string'||!/^[a-f0-9]{64}$/.test(raw.sourceHash)||typeof raw.releaseEpoch!=='string'||!/^[1-9][0-9]*$/.test(raw.releaseEpoch)||(!directPrepare && expiresAt>deadline(session.expiresAt)))throw new Error('原计划回执不匹配')
 if(original && !samePlan(original,raw.plan))throw new Error('原任务对象或范围发生变化')
 if(directPrepare && raw.status === 'RESERVED' && !raw.preparation)throw new Error('原提交结果尚未确认')
 return raw
}
function preparation(result:any,session:GenerationSubmission,context:RuntimeStamp):GenerationPreparation {
 validateGenerationPlan(result?.generationPlan,session.commandId,session.input)
 const expiresAt = deadline(result.expiresAt)
 const reserved = session.reservation
 if(result.commandId!==session.commandId||result.verb!=='generate'||typeof result.inputHash!=='string'||!/^[a-f0-9]{64}$/.test(result.inputHash)||typeof result.sourceHash!=='string'||!/^[a-f0-9]{64}$/.test(result.sourceHash)||typeof result.releaseEpoch!=='string'||!/^[1-9][0-9]*$/.test(result.releaseEpoch))throw new Error('生成请求回执不匹配')
 if(reserved && (!samePlan(result.generationPlan,reserved.plan)||expiresAt>deadline(reserved.expiresAt)))throw new Error('执行预确认与固定计划不匹配')
 command(result.previewId);return {...result,context}
}
function submissionPlan(session: GenerationSubmission): GenerationPlan {
 const plan = session.prepared?.generationPlan ?? session.reservation?.plan
 if (!plan) throw new Error('原任务编号尚未确认')
 return plan
}
/** Each write uses the original immutable command. Its outcome gates the next stage. */
export async function reserveGeneration(session:GenerationSubmission):Promise<void>{
 if(!['draft','reserve-verification'].includes(session.phase))throw new Error('原计划结果待确认或已经固定，请读取原命令')
 const context=owner(session);active(session);validInput(session.input);command(session.commandId);session.phase='reserving';persistGenerationSubmission(session)
 try {const result=await request.post(`${base}/reserve/generate`,{commandId:session.commandId,input:{...session.input},expiresAt:session.expiresAt,...expected(context)},generationWriteOptions);nativeDemoContextUnchanged(context);session.reservation=reservation(result,session);session.phase=session.reservation.status==='CANCELLED'?'cancelled':session.reservation.status==='EXPIRED'?'expired':session.reservation.status==='SUBMITTED'?'commit-unknown':'reserved';}
 catch(error){failedWrite(session,'reserve',error);throw error}finally{persistGenerationSubmission(session)}
}
/** Read only; errors retain the original pending command and its immutable body. */
export async function readGenerationReservation(session:GenerationSubmission):Promise<void>{
 const context=owner(session);const prior=session.phase;
 const result=await request.get(`${base}/reserve/generate/${command(session.commandId)}`,generationReadOptions);nativeDemoContextUnchanged(context)
 session.reservation=reservation(result,session)
 session.expiresAt=session.reservation.expiresAt
 if(session.reservation.status==='CANCELLED')session.phase='cancelled'
 else if(session.reservation.status==='SUBMITTED')session.phase='commit-unknown'
 else if(session.reservation.status==='EXPIRED'||deadline(session.reservation.expiresAt)<=Date.now())session.phase='expired'
 else if(prior==='prepare-unknown'&&session.reservation.preparation){
  if(!session.preparingContext)throw new Error('原执行预确认上下文缺失')
  session.prepared=preparation(session.reservation.preparation,session,session.preparingContext);session.phase=deadline(session.prepared.expiresAt)<=Date.now()?'expired':'prepared'
 }
 else if(prior==='cancel-unknown')session.phase=session.prepared?'prepared':'reserved'
 else if(['reserve-unknown','reserve-verification','reserving'].includes(prior))session.phase='reserved'
 persistGenerationSubmission(session)
 // A RESERVED read without the original preview never makes a write replayable.
}
export async function prepareGeneration(session:GenerationSubmission):Promise<void>{
 if(!['draft','reserved','prepare-verification'].includes(session.phase))throw new Error('请先核对原提交结果')
 const context=owner(session);validInput(session.input);command(session.commandId);if(session.reservation)active(session)
 session.preparingContext=context;session.phase='preparing';persistGenerationSubmission(session)
 try {
  const result:any=await request.post(`${base}/prepare/generate`,{commandId:session.commandId,input:{...session.input},...expected(context)},generationWriteOptions);nativeDemoContextUnchanged(context)
  session.prepared=preparation(result,session,context)
  if(!session.reservation)session.expiresAt=session.prepared.expiresAt
  if(deadline(session.prepared.expiresAt)<=Date.now()){session.phase='expired';throw new Error('原执行预确认已到期')}
  session.phase='prepared' 
 }catch(error){if(session.phase!=='expired')failedWrite(session,'prepare',error);throw error}finally{persistGenerationSubmission(session)}
}
export async function commitGeneration(session:GenerationSubmission):Promise<GenerationReceipt>{
 if(!['prepared','commit-verification'].includes(session.phase)||!session.prepared)throw new Error('需要有效的原执行预确认，不能自动重新准备')
 owner(session);active(session)
 if(deadline(session.prepared.expiresAt)<=Date.now()){session.phase='expired';persistGenerationSubmission(session);throw new Error('原执行预确认已到期，不能刷新期限')}
 const prepared=session.prepared;nativeDemoContextUnchanged(prepared.context);session.phase='committing';persistGenerationSubmission(session)
 try{
  const result:any=await request.post(`${base}/commit/generate`,{commandId:session.commandId,previewId:prepared.previewId},generationWriteOptions);nativeDemoContextUnchanged(prepared.context)
  if(result?.mutation)throw new Error('生成回执类型不匹配')
  session.receipt=generationReceipt(result?.generation,prepared.generationPlan,prepared.context);session.phase='submitted';return session.receipt!
 }catch(error){failedWrite(session,'commit',error);throw error}finally{persistGenerationSubmission(session)}
}
export async function cancelGenerationReservation(session:GenerationSubmission):Promise<void>{
 if(!session.reservation||['committing','commit-unknown','submitted','reserving','preparing','cancelling','cancel-unknown'].includes(session.phase))throw new Error('请先确认原请求结果，不能放弃可能已执行的任务')
 const context=owner(session);session.phase='cancelling';persistGenerationSubmission(session)
 try{const result=await request.post(`${base}/reservations/generate/${session.reservation.plan.jobId}/cancel`,{commandId:session.commandId,...expected(context)},generationWriteOptions);nativeDemoContextUnchanged(context);const value=reservation(result,session);if(value.status!=='CANCELLED')throw new Error('原计划取消尚未确认');session.reservation=value;session.phase='cancelled'}catch(error){session.phase='cancel-unknown';throw error}finally{persistGenerationSubmission(session)}
}

export async function readGenerationExecution(session:GenerationSubmission):Promise<GenerationReceipt>{
 const plan = submissionPlan(session)
 const context=owner(session);const result:any=await request.get(`${base}/generate/${command(plan.jobId)}`,generationReadOptions);nativeDemoContextUnchanged(context)
 session.receipt=generationReceipt(result,plan,context);session.phase='submitted';persistGenerationSubmission(session);return session.receipt!
}
