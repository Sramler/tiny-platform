import request from '@tiny-platform/ui-infrastructure/utils/request'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { nativeDemoContext, nativeDemoContextUnchanged, validateGenerationPlan, type GenerationPlan, type GenerationReceipt, type RuntimeStamp } from './demoExportUsage'
export type GenerationInput = { firstDate: string; days: number; rowsPerDay: number; productCode: string }
export type GenerationReservation = { plan: GenerationPlan; status: 'RESERVED'|'CANCELLED'|'EXPIRED'|'SUBMITTED'; expiresAt: string; sourceHash: string; releaseEpoch: string; preparation?: Omit<GenerationPreparation,'context'>|null }
export type GenerationPreparation = { previewId: string; commandId: string; verb: 'generate'; inputHash: string; sourceHash: string; releaseEpoch: string; expiresAt: string; generationPlan: GenerationPlan; context: RuntimeStamp }
export type GenerationSubmission = {
 commandId: string; input: GenerationInput; expiresAt: string; owner: RuntimeStamp
 phase: 'draft'|'reserving'|'reserve-verification'|'reserve-unknown'|'reserved'|'preparing'|'prepare-verification'|'prepare-unknown'|'prepared'|'committing'|'commit-verification'|'commit-unknown'|'submitted'|'cancelling'|'cancel-unknown'|'cancelled'|'expired'
 reservation?: GenerationReservation; prepared?: GenerationPreparation; preparingContext?: RuntimeStamp; receipt?: GenerationReceipt
}
const base='/demo/export-usage'
const local={nativeDemoDraftErrorsLocally:true}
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
export function discardGenerationSubmission(session:GenerationSubmission){owner(session);if(!['draft','cancelled','expired'].includes(session.phase))throw new Error('必须先明确取消原计划或确认其已到期');sessionStorage.removeItem(storageKey(session.owner))}
function samePlan(left:GenerationPlan,right:GenerationPlan){return ['jobId','commandId','productCode','firstRowId','lastRowId','inputHash','definitionHash'].every(k=>(left as any)[k]===(right as any)[k])&&Number(left.expectedRows)===Number(right.expectedRows)}
function command(value:string){if(!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value))throw new Error('原命令编号无效');return value}
function owner(session:GenerationSubmission){const current=nativeDemoContext();if(current.subjectId!==session.owner.subjectId||current.scopeType!==session.owner.scopeType||current.scopeId!==session.owner.scopeId)throw new Error('身份或作用域已变化，不能操作原计划');return current}
function expected(context:RuntimeStamp){return {expectedActorId:context.subjectId,expectedScopeType:context.scopeType,expectedScopeId:context.scopeId}}
function deadline(value:string){const result=Date.parse(value);if(typeof value!=='string'||!Number.isFinite(result))throw new Error('计划期限无效');return result}
function active(session:GenerationSubmission){if(deadline(session.reservation?.expiresAt??session.expiresAt)<=Date.now()){session.phase='expired';persistGenerationSubmission(session);throw new Error('原计划已到期，不能续期或重新执行')}}
function validInput(input:GenerationInput){if(!/^\d{4}-\d{2}-\d{2}$/.test(input.firstDate)||!input.productCode.trim()||input.productCode.length>64||!Number.isSafeInteger(input.days)||!Number.isSafeInteger(input.rowsPerDay)||input.days<1||input.days>366||input.rowsPerDay<1||input.rowsPerDay>2000||input.days*input.rowsPerDay>10000)throw new Error('请配置有效日期、产品编码和最多10000行的固定计划')}
export function newGenerationSubmission(input:GenerationInput,expiresAt:string):GenerationSubmission {validInput(input);if(deadline(expiresAt)<=Date.now())throw new Error('请选择未来的计划到期时间');return {commandId:crypto.randomUUID(),input:{...input},expiresAt:new Date(expiresAt).toISOString(),owner:nativeDemoContext(),phase:'draft'}}
function reservation(raw:any,session:GenerationSubmission):GenerationReservation {
 validateGenerationPlan(raw?.plan,session.commandId,session.input)
 if(!['RESERVED','CANCELLED','EXPIRED','SUBMITTED'].includes(raw.status)||typeof raw.sourceHash!=='string'||!/^[a-f0-9]{64}$/.test(raw.sourceHash)||typeof raw.releaseEpoch!=='string'||!/^[1-9][0-9]*$/.test(raw.releaseEpoch)||deadline(raw.expiresAt)>deadline(session.expiresAt))throw new Error('原计划回执不匹配')
 if(session.reservation&&!samePlan(session.reservation.plan,raw.plan))throw new Error('固定计划对象或范围发生变化')
 return raw
}
function preparation(result:any,session:GenerationSubmission,context:RuntimeStamp):GenerationPreparation {
 if(!session.reservation)throw new Error('固定计划缺失')
 validateGenerationPlan(result?.generationPlan,session.commandId,session.input)
 if(result.commandId!==session.commandId||result.verb!=='generate'||!samePlan(result.generationPlan,session.reservation.plan)||typeof result.inputHash!=='string'||!/^[a-f0-9]{64}$/.test(result.inputHash)||typeof result.sourceHash!=='string'||!/^[a-f0-9]{64}$/.test(result.sourceHash)||typeof result.releaseEpoch!=='string'||!/^[1-9][0-9]*$/.test(result.releaseEpoch)||deadline(result.expiresAt)>deadline(session.reservation.expiresAt))throw new Error('执行预确认与固定计划不匹配')
 command(result.previewId);return {...result,context}
}
function generationReceipt(result:any,session:GenerationSubmission,context:RuntimeStamp):GenerationReceipt {
 const count=Number(session.reservation?.plan.expectedRows)
 const canonicalCount=(v:unknown)=>typeof v==='number'&&Number.isSafeInteger(v)&&v>=0||typeof v==='string'&&/^(0|[1-9][0-9]*)$/.test(v)&&Number.isSafeInteger(Number(v))
 if(!result||result.jobId!==session.reservation?.plan.jobId||typeof result.revision!=='string'||!/^[1-9][0-9]*$/.test(result.revision)||!['PENDING','RUNNING','PUBLISHED','FAILED','EXPIRED'].includes(result.status)||!canonicalCount(result.expectedRows)||Number(result.expectedRows)!==count||!canonicalCount(result.stagedRows)||Number(result.stagedRows)>count||typeof result.authorityUntil!=='string'||!Number.isFinite(Date.parse(result.authorityUntil)))throw new Error('生成提交结果尚未确认，请读取原任务，不能重新提交')
 return {...result,preview:context}
}
/** Exactly one stage per explicit user action. Verification completion never calls these functions. */
export async function reserveGeneration(session:GenerationSubmission):Promise<void>{
 if(!['draft','reserve-verification'].includes(session.phase))throw new Error('原计划结果待确认或已经固定，请读取原命令')
 const context=owner(session);active(session);validInput(session.input);command(session.commandId);session.phase='reserving';persistGenerationSubmission(session)
 try {const result=await request.post(`${base}/reserve/generate`,{commandId:session.commandId,input:{...session.input},expiresAt:session.expiresAt,...expected(context)},local);nativeDemoContextUnchanged(context);session.reservation=reservation(result,session);session.phase=session.reservation.status==='CANCELLED'?'cancelled':session.reservation.status==='EXPIRED'?'expired':'reserved';}
 catch(error){session.phase=isOperationVerificationRequired(error)?'reserve-verification':'reserve-unknown';throw error}finally{persistGenerationSubmission(session)}
}
/** Read only; errors retain the original pending command and its immutable body. */
export async function readGenerationReservation(session:GenerationSubmission):Promise<void>{
 const context=owner(session);const prior=session.phase;
 const result=await request.get(`${base}/reserve/generate/${command(session.commandId)}`,{nativeDemoResultErrorsLocally:true});nativeDemoContextUnchanged(context)
 session.reservation=reservation(result,session)
 if(session.reservation.status==='CANCELLED')session.phase='cancelled'
 else if(session.reservation.status==='EXPIRED'||deadline(session.reservation.expiresAt)<=Date.now())session.phase='expired'
 else if(session.reservation.status==='SUBMITTED')session.phase='commit-unknown'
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
 if(!['reserved','prepare-verification'].includes(session.phase))throw new Error('请先确认固定计划，原预确认不可自动重建')
 const context=owner(session);active(session);if(!session.reservation)throw new Error('固定计划缺失');session.preparingContext=context;session.phase='preparing';persistGenerationSubmission(session)
 try {
  const result:any=await request.post(`${base}/prepare/generate`,{commandId:session.commandId,input:{...session.input},...expected(context)},local);nativeDemoContextUnchanged(context)
  session.prepared=preparation(result,session,context)
  if(deadline(session.prepared.expiresAt)<=Date.now()){session.phase='expired';throw new Error('原执行预确认已到期')}
  session.phase='prepared' 
 }catch(error){if(session.phase!=='expired')session.phase=isOperationVerificationRequired(error)?'prepare-verification':'prepare-unknown';throw error}finally{persistGenerationSubmission(session)}
}
export async function commitGeneration(session:GenerationSubmission):Promise<GenerationReceipt>{
 if(!['prepared','commit-verification'].includes(session.phase)||!session.prepared||!session.reservation)throw new Error('需要有效的原执行预确认，不能自动重新准备')
 owner(session);nativeDemoContextUnchanged(session.prepared.context);active(session)
 if(deadline(session.prepared.expiresAt)<=Date.now()){session.phase='expired';persistGenerationSubmission(session);throw new Error('原执行预确认已到期，不能刷新期限')}
 const prepared=session.prepared;session.phase='committing';persistGenerationSubmission(session)
 try{
  const result:any=await request.post(`${base}/commit/generate`,{commandId:session.commandId,previewId:prepared.previewId},local);nativeDemoContextUnchanged(prepared.context)
  if(result?.mutation)throw new Error('生成回执类型不匹配')
  session.receipt=generationReceipt(result?.generation,session,prepared.context);session.phase='submitted';return session.receipt!
 }catch(error){session.phase=isOperationVerificationRequired(error)?'commit-verification':'commit-unknown';throw error}finally{persistGenerationSubmission(session)}
}
export async function cancelGenerationReservation(session:GenerationSubmission):Promise<void>{
 if(!session.reservation||['committing','commit-unknown','submitted','reserving','preparing','cancelling','cancel-unknown'].includes(session.phase))throw new Error('请先确认原请求结果，不能放弃可能已执行的任务')
 const context=owner(session);session.phase='cancelling';persistGenerationSubmission(session)
 try{const result=await request.post(`${base}/reservations/generate/${session.reservation.plan.jobId}/cancel`,{commandId:session.commandId,...expected(context)},local);nativeDemoContextUnchanged(context);const value=reservation(result,session);if(value.status!=='CANCELLED')throw new Error('原计划取消尚未确认');session.reservation=value;session.phase='cancelled'}catch(error){session.phase='cancel-unknown';throw error}finally{persistGenerationSubmission(session)}
}

export async function readGenerationExecution(session:GenerationSubmission):Promise<GenerationReceipt>{
 if(!session.reservation)throw new Error('请先读取原固定计划')
 const context=owner(session);const result:any=await request.get(`${base}/generate/${session.reservation.plan.jobId}`,{nativeDemoResultErrorsLocally:true});nativeDemoContextUnchanged(context)
 session.receipt=generationReceipt(result,session,context);session.phase='submitted';persistGenerationSubmission(session);return session.receipt!
}
