import { beforeEach, expect, it, vi } from 'vitest'
const state=vi.hoisted(()=>({user:{value:null as any},get:vi.fn(),post:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:state.user})}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:{get:state.get,post:state.post},isNativeDemoDraftRejection:()=>false}))
import { newGenerationSubmission,reserveGeneration,prepareGeneration,commitGeneration,readGenerationReservation,cancelGenerationReservation,restoreGenerationSubmission,readGenerationExecution,discardGenerationSubmission } from './demoGeneration'
const jobId='12345678-1234-1234-1234-123456789abc',previewId='22345678-1234-1234-1234-123456789abc'
const input={firstDate:'2026-11-17',days:1,rowsPerDay:2,productCode:'OWNED'}
const draft=()=>newGenerationSubmission(input,new Date(Date.now()+15*60000).toISOString())
function response(s:ReturnType<typeof draft>){return {plan:{jobId,commandId:s.commandId,productCode:'OWNED',expectedRows:'2',firstRowId:'9007199254740993',lastRowId:'9007199254740994',inputHash:'c'.repeat(64),definitionHash:'d'.repeat(64)},status:'RESERVED',expiresAt:s.expiresAt,sourceHash:'a'.repeat(64),releaseEpoch:'17',preparation:null}}
function preparation(s:ReturnType<typeof draft>){return {previewId,commandId:s.commandId,verb:'generate',inputHash:'f'.repeat(64),sourceHash:'e'.repeat(64),releaseEpoch:'18',expiresAt:new Date(Date.now()+60000).toISOString(),generationPlan:s.reservation!.plan}}
function receipt(){return {jobId,revision:'1',status:'PENDING',expectedRows:'2',stagedRows:'0',authorityUntil:new Date(Date.now()+60000).toISOString()}}
async function reserved(){const s=draft();state.post.mockResolvedValueOnce(response(s));await reserveGeneration(s);return s}
async function prepared(){const s=await reserved();state.post.mockResolvedValueOnce(preparation(s));await prepareGeneration(s);return s}
beforeEach(()=>{vi.resetAllMocks();sessionStorage.clear();state.user.value={id:'7',activeScopeType:'TENANT',activeScopeId:'11',permissionsVersion:'p1'}})
it('requires three independent manual calls and retains exact IDs and body while fresh preparation captures current authority',async()=>{
 const s=await reserved();expect(state.post).toHaveBeenCalledTimes(1);expect(s.phase).toBe('reserved');expect(s.prepared).toBeUndefined();
 state.user.value={...state.user.value,permissionsVersion:'p2'};state.post.mockResolvedValueOnce(preparation(s));await prepareGeneration(s);expect(state.post).toHaveBeenCalledTimes(2);expect(s.phase).toBe('prepared');expect(s.prepared?.context.permissionsVersion).toBe('p2');
 expect(state.post.mock.calls[1]![1]).toMatchObject({commandId:s.commandId,input,expectedActorId:'7',expectedScopeType:'TENANT',expectedScopeId:'11'});
 state.post.mockResolvedValueOnce({generation:receipt(),mutation:null});await commitGeneration(s);expect(state.post.mock.calls[2]![1]).toEqual({commandId:s.commandId,previewId});expect(s.phase).toBe('submitted');await expect(commitGeneration(s)).rejects.toThrow();expect(state.post).toHaveBeenCalledTimes(3)
})
it('reconciles an unknown reservation using GET only and never reserves again',async()=>{
 const s=draft();state.post.mockRejectedValueOnce(new Error('timeout'));await expect(reserveGeneration(s)).rejects.toThrow();expect(s.phase).toBe('reserve-unknown');await expect(reserveGeneration(s)).rejects.toThrow();state.get.mockResolvedValueOnce(response(s));await readGenerationReservation(s);expect(s.phase).toBe('reserved');expect(state.post).toHaveBeenCalledOnce();expect(state.get).toHaveBeenCalledWith(`/demo/export-usage/reserve/generate/${s.commandId}`,{nativeDemoResultErrorsLocally:true})
})
it('keeps unknown command and body across refresh and denied readback',async()=>{
 const s=draft();state.post.mockRejectedValueOnce(new Error('timeout'));await expect(reserveGeneration(s)).rejects.toThrow();const restored=restoreGenerationSubmission()!;expect(restored.commandId).toBe(s.commandId);expect(restored.input).toEqual(input);state.get.mockRejectedValueOnce({response:{status:403}});await expect(readGenerationReservation(restored)).rejects.toBeDefined();expect(restored.phase).toBe('reserve-unknown');await expect(reserveGeneration(restored)).rejects.toThrow();expect(state.post).toHaveBeenCalledOnce()
})
it('rejects identity or scope changes before preparing without creating a new command',async()=>{
 const s=await reserved();state.user.value={...state.user.value,activeScopeId:'12'};await expect(prepareGeneration(s)).rejects.toThrow('身份或作用域');expect(state.post).toHaveBeenCalledOnce();expect(restoreGenerationSubmission()).toBeNull()
})
it('rejects a changed preparation context at final confirmation',async()=>{
 const s=await prepared();state.user.value={...state.user.value,permissionsVersion:'p2'};await expect(commitGeneration(s)).rejects.toThrow('身份、作用域或授权版本');expect(state.post).toHaveBeenCalledTimes(2)
})
it('does not adopt a delayed reservation into another identity',async()=>{
 const s=draft();let finish!:(v:any)=>void;state.post.mockReturnValueOnce(new Promise(resolve=>{finish=resolve}));const pending=reserveGeneration(s);state.user.value={...state.user.value,id:'8'};finish(response(s));await expect(pending).rejects.toThrow();expect(s.phase).toBe('reserve-unknown');expect(s.reservation).toBeUndefined()
})
it('keeps a challenged plan for a second manual call without verification-event replay',async()=>{
 const s=draft();state.post.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:demo:usage:generate'}}});await expect(reserveGeneration(s)).rejects.toBeDefined();expect(s.phase).toBe('reserve-verification');window.dispatchEvent(new Event('tiny:operation-verification-complete'));expect(state.post).toHaveBeenCalledOnce();state.post.mockResolvedValueOnce(response(s));await reserveGeneration(s);expect(state.post).toHaveBeenCalledTimes(2)
})
it('recovers only the original preparation by GET after an uncertain prepare',async()=>{
 const s=await reserved(),p=preparation(s);state.post.mockRejectedValueOnce(new Error('lost'));await expect(prepareGeneration(s)).rejects.toThrow();state.get.mockResolvedValueOnce({...response(s),preparation:p});await readGenerationReservation(s);expect(s.phase).toBe('prepared');expect(s.prepared?.previewId).toBe(previewId);expect(state.post).toHaveBeenCalledTimes(2)
})
it('never re-prepares when the original preview expires',async()=>{
 const s=await prepared();s.prepared!.expiresAt=new Date(0).toISOString();await expect(commitGeneration(s)).rejects.toThrow('已到期');expect(s.phase).toBe('expired');await expect(prepareGeneration(s)).rejects.toThrow();expect(state.post).toHaveBeenCalledTimes(2)
})
it('does not renew an expired reservation',async()=>{
 const s=await reserved();s.reservation!.expiresAt=new Date(0).toISOString();await expect(prepareGeneration(s)).rejects.toThrow('已到期');expect(state.post).toHaveBeenCalledOnce()
})
it('retains unknown commit until exact task readback, never submits another commit',async()=>{
 const s=await prepared();state.post.mockRejectedValueOnce(new Error('lost'));await expect(commitGeneration(s)).rejects.toThrow();await expect(commitGeneration(s)).rejects.toThrow();state.get.mockResolvedValueOnce({...response(s),status:'SUBMITTED'});await readGenerationReservation(s);expect(s.phase).toBe('commit-unknown');state.get.mockResolvedValueOnce(receipt());await readGenerationExecution(s);expect(s.phase).toBe('submitted');expect(state.post).toHaveBeenCalledTimes(3)
})
it('cancels explicitly using the original task and command, never clearing an unconfirmed commit',async()=>{
 const s=await reserved();state.post.mockResolvedValueOnce({...response(s),status:'CANCELLED'});await cancelGenerationReservation(s);expect(state.post.mock.calls[1]![0]).toBe(`/demo/export-usage/reservations/generate/${jobId}/cancel`);expect(state.post.mock.calls[1]![1]).toMatchObject({commandId:s.commandId,expectedActorId:'7'});expect(state.post.mock.calls[1]![1]).not.toHaveProperty('jobId');discardGenerationSubmission(s);expect(restoreGenerationSubmission()).toBeNull()
})
it.each([null,{commandId:previewId},{productCode:'OTHER'},{expectedRows:'3'},{expectedRows:'02'},{firstRowId:1},{lastRowId:'9223372036854775808'},{inputHash:'bad'},{definitionHash:null},{jobId:'bad'}])('rejects a malformed or mismatched fixed plan without preparing: %j',async patch=>{
 const s=draft(),result=response(s);state.post.mockResolvedValueOnce({...result,plan:patch===null?null:{...result.plan,...patch}});await expect(reserveGeneration(s)).rejects.toThrow();expect(s.phase).toBe('reserve-unknown');expect(state.post).toHaveBeenCalledOnce()
})
it('does not confuse the fixed submission deadline with the independently captured execution authority deadline',async()=>{
 const s=await prepared();state.post.mockResolvedValueOnce({generation:{...receipt(),authorityUntil:new Date(Date.now()+30*60000).toISOString()},mutation:null});await commitGeneration(s);expect(s.phase).toBe('submitted');expect(Date.parse(s.receipt!.authorityUntil)).toBeGreaterThan(Date.parse(s.reservation!.expiresAt))
})
it('requires readback before another explicit cancellation after an unknown cancel result',async()=>{
 const s=await reserved();state.post.mockRejectedValueOnce(new Error('lost'));await expect(cancelGenerationReservation(s)).rejects.toThrow();await expect(cancelGenerationReservation(s)).rejects.toThrow();expect(state.post).toHaveBeenCalledTimes(2);state.get.mockResolvedValueOnce(response(s));await readGenerationReservation(s);state.post.mockResolvedValueOnce({...response(s),status:'CANCELLED'});await cancelGenerationReservation(s);expect(s.phase).toBe('cancelled')
})
