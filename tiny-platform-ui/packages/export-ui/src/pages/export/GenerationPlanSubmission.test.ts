import { mount, flushPromises } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach,beforeEach,expect,it,vi } from 'vitest'
const api=vi.hoisted(()=>({reserve:vi.fn(),prepare:vi.fn(),commit:vi.fn(),read:vi.fn(),cancel:vi.fn(),execution:vi.fn(),persist:vi.fn(),unchanged:vi.fn()}))
vi.mock('../../api/demoGeneration',()=>({reserveGeneration:api.reserve,prepareGeneration:api.prepare,commitGeneration:api.commit,readGenerationReservation:api.read,cancelGenerationReservation:api.cancel,readGenerationExecution:api.execution,persistGenerationSubmission:api.persist}))
vi.mock('../../api/demoExportUsage',()=>({nativeDemoContextUnchanged:api.unchanged}))
import GenerationPlanSubmission from './GenerationPlanSubmission.vue'
let wrapper:ReturnType<typeof mount>
const owner={subjectId:'7',scopeType:'PLATFORM' as const,scopeId:null,permissionsVersion:'p1'}
function session(){return reactive<any>({commandId:'12345678-1234-1234-1234-123456789abc',input:{firstDate:'2026-11-17',days:1,rowsPerDay:2,productCode:'OWNED'},expiresAt:new Date(Date.now()+900000).toISOString(),owner,phase:'draft'})}
function reserve(s:any){s.reservation={plan:{jobId:'22345678-1234-1234-1234-123456789abc',firstRowId:'41',lastRowId:'42',expectedRows:'2'},expiresAt:s.expiresAt,status:'RESERVED'};s.phase='reserved'}
function render(s:any){return wrapper=mount(GenerationPlanSubmission,{props:{session:s},global:{stubs:{'a-alert':{props:['message'],template:'<p>{{message}}</p>'},'a-form':{template:'<div><slot/></div>'},'a-form-item':{template:'<div><slot/></div>'},'a-input':{props:['value','disabled'],template:'<input :value="value" :disabled="disabled" />'},'a-input-number':{props:['value','disabled'],template:'<input :value="value" :disabled="disabled" />'},'a-button':{props:['disabled','loading'],template:'<button :disabled="disabled||loading"><slot/></button>'},'a-space':{template:'<div><slot/></div>'},'a-descriptions':{template:'<dl><slot/></dl>'},'a-descriptions-item':{props:['label'],template:'<div>{{label}}<slot/></div>'}}}})}
const click=async(text:string)=>{await wrapper.findAll('button').find(b=>b.text()===text)!.trigger('click');await flushPromises()}
beforeEach(()=>{vi.clearAllMocks();api.reserve.mockImplementation(async(s:any)=>reserve(s));api.prepare.mockImplementation(async(s:any)=>{s.prepared={expiresAt:new Date(Date.now()+60000).toISOString()};s.phase='prepared'});api.commit.mockImplementation(async(s:any)=>{s.phase='submitted';return {jobId:s.reservation.plan.jobId,preview:owner}});api.cancel.mockImplementation(async(s:any)=>{s.phase='cancelled';s.reservation.status='CANCELLED'})})
afterEach(()=>wrapper?.unmount())
it('shows exact reserved objects, locks input, and requires separate preparation and confirmation clicks',async()=>{
 const s=session();render(s);await click('固定生成计划');expect(api.reserve).toHaveBeenCalledOnce();expect(api.prepare).not.toHaveBeenCalled();expect(api.commit).not.toHaveBeenCalled();expect(wrapper.text()).toContain('41 – 42');expect(wrapper.text()).toContain('不代表获得执行授权');expect(wrapper.find('input[aria-label="起始日期"]').attributes('disabled')).toBeDefined();
 await click('按当前授权准备执行');expect(api.prepare).toHaveBeenCalledOnce();expect(api.commit).not.toHaveBeenCalled();window.dispatchEvent(new Event('tiny:operation-verification-complete'));await flushPromises();expect(api.commit).not.toHaveBeenCalled();await click('确认生成');expect(api.commit).toHaveBeenCalledOnce();expect(wrapper.emitted('submitted')).toHaveLength(1)
})
it('preserves a challenged plan and waits for another manual click',async()=>{
 const s=session();api.reserve.mockImplementationOnce(async()=>{s.phase='reserve-verification';throw {response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:demo:usage:generate'}}}});render(s);await click('固定生成计划');expect(wrapper.text()).toContain('再次手动点击');expect(s.input.productCode).toBe('OWNED');window.dispatchEvent(new Event('tiny:operation-verification-complete'));await flushPromises();expect(api.reserve).toHaveBeenCalledOnce();await click('固定生成计划');expect(api.reserve).toHaveBeenCalledTimes(2)
})
it('offers read-only recovery for unknown reservation and preserves it when readback is denied',async()=>{
 const s=session();s.phase='reserve-unknown';api.read.mockRejectedValueOnce(new Error('403 denied'));render(s);expect(wrapper.findAll('button').some(b=>b.text()==='固定生成计划')).toBe(false);await click('读取原计划');expect(api.read).toHaveBeenCalledWith(s);expect(api.reserve).not.toHaveBeenCalled();expect(api.prepare).not.toHaveBeenCalled();expect(s.phase).toBe('reserve-unknown');expect(s.input.productCode).toBe('OWNED')
})
it('rejects a changed owner before sending reservation',async()=>{
 const s=session();api.unchanged.mockImplementationOnce(()=>{throw new Error('Context changed')});render(s);await click('固定生成计划');expect(api.reserve).not.toHaveBeenCalled();expect(wrapper.text()).toContain('Context changed')
})
it('requires explicit cancellation before asking for a new plan',async()=>{
 const s=session();reserve(s);render(s);expect(wrapper.findAll('button').some(b=>b.text()==='新建另一份计划')).toBe(false);await click('取消原计划');expect(api.cancel).toHaveBeenCalledOnce();expect(wrapper.emitted('newPlan')).toBeUndefined();await click('新建另一份计划');expect(wrapper.emitted('newPlan')).toHaveLength(1);expect(api.reserve).not.toHaveBeenCalled()
})
it('keeps an empty plan deadline as a form error without throwing or reserving',async()=>{
 const s=session();render(s);await wrapper.find('input[aria-label="计划到期时间"]').setValue('');await click('固定生成计划');expect(api.reserve).not.toHaveBeenCalled();expect(wrapper.text()).toContain('请输入有效的计划到期时间')
})
it('does not let a completed request from an old session clear the new session busy state',async()=>{
 const first=session(),second=session();second.commandId='32345678-1234-1234-1234-123456789abc';let finishFirst!:()=>void,finishSecond!:()=>void;
 api.reserve.mockImplementationOnce(()=>new Promise<void>(resolve=>{finishFirst=resolve})).mockImplementationOnce(()=>new Promise<void>(resolve=>{finishSecond=resolve}));render(first);
 await wrapper.findAll('button').find(b=>b.text()==='固定生成计划')!.trigger('click');await wrapper.setProps({session:second});await wrapper.findAll('button').find(b=>b.text()==='固定生成计划')!.trigger('click');
 finishFirst();await flushPromises();expect(wrapper.findAll('button').find(b=>b.text()==='固定生成计划')!.attributes('disabled')).toBeDefined();finishSecond();await flushPromises();expect(wrapper.findAll('button').find(b=>b.text()==='固定生成计划')!.attributes('disabled')).toBeUndefined()
})
