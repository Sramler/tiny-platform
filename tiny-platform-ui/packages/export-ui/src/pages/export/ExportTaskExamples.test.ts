import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick, ref } from 'vue'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
const state=vi.hoisted(()=>({user:null as any,post:vi.fn(),success:vi.fn(),error:vi.fn(),info:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:{post:state.post}}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:state.user})}))
vi.mock('ant-design-vue',()=>({Modal:{info:state.info},message:{success:state.success,error:state.error}}))
import View from './ExportTaskExamples.vue'
import { useExportAction } from './useExportAction'
const Passthrough=defineComponent({template:'<div><slot/></div>'});const Button=defineComponent({emits:['click'],template:'<button @click="$emit(\'click\')"><slot/></button>'})
const wrappers:any[]=[]
function mountView(){const wrapper=mount(View,{global:{stubs:Object.fromEntries([...['a-typography-title','a-typography-paragraph','a-tag','a-descriptions','a-descriptions-item','a-space','a-alert'].map(n=>[n,Passthrough]),['a-button',Button]])}});wrappers.push(wrapper);return wrapper}
async function flush(){await Promise.resolve();await nextTick();await Promise.resolve()}
function button(wrapper:any,text:string){return wrapper.findAll('button').find((b:any)=>b.text().includes(text))!}
beforeEach(()=>{vi.clearAllMocks();state.user=ref({id:'7',userId:'7',activeScopeType:'TENANT',activeScopeId:'11',permissionsVersion:'pv1'});vi.stubGlobal('URL',{createObjectURL:vi.fn(()=> 'blob:owned'),revokeObjectURL:vi.fn()});vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{})})
afterEach(()=>{for(const w of wrappers.splice(0))w.unmount();vi.unstubAllGlobals()})
const job='12345678-1234-1234-1234-123456789abc'
function prepared(body:any,mode:string){return {previewId:job,commandId:body.commandId,mode,inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60_000).toISOString()}}
function respond(mode: 'SYNC' | 'ASYNC', result: unknown) {
  state.post.mockImplementation(async (url, body) => url.includes('/prepare/') ? prepared(body, mode) : result)
}
describe('native export examples',()=>{
 it.each(['SYNC', 'ASYNC'] as const)('shows the submitted %s job retention limit on the export page', async mode => {
   const detail = '导出文件的保留空间暂时不足，请等待空间释放后重试。'
   const problem = { status: 429, error: 'export_retention_capacity_exhausted', detail }
   state.post.mockImplementation(async (url, body) => {
     if (url.includes('/prepare/')) return prepared(body, mode)
     const data = mode === 'SYNC' ? new Blob([JSON.stringify(problem)], { type: 'application/problem+json' }) : problem
     throw { response: { status: 429, data } }
   })
   const wrapper = mountView()
   await button(wrapper, '导出示例数据').trigger('click')
   await vi.waitFor(() => expect(state.error).toHaveBeenCalledWith(detail))
   expect(state.post).toHaveBeenCalledTimes(2)
   expect(state.success).not.toHaveBeenCalled()
   expect(URL.createObjectURL).not.toHaveBeenCalled()
 })
 it('shows temporary load without guessing a storage quota for an empty HTTP 429', async () => {
   state.post.mockRejectedValueOnce({ response: { status: 429, data: '' } })
   const wrapper = mountView()
   await button(wrapper, '导出示例数据').trigger('click')
   await vi.waitFor(() => expect(state.error).toHaveBeenCalledWith('导出服务暂时繁忙，请稍后重试。'))
 })
 it.each([
   { status: 422, problem: { error: 'export_capacity_exceeded', detail: '本次导出最多支持 100 行，请缩小导出范围后重试。' } },
   { status: 403, problem: { detail: '缺少当前作用域的导出权限' } },
 ])('shows the supplied problem detail for HTTP $status', async ({ status, problem }) => {
   state.post.mockRejectedValueOnce({ response: { status, data: problem } })
   const wrapper = mountView()
   await button(wrapper, '导出示例数据').trigger('click')
   await flush()
   expect(state.error).toHaveBeenCalledWith(problem.detail)
   expect(state.post).toHaveBeenCalledOnce()
 })
 it('reads a capacity response returned as a blob without starting a download', async () => {
   const detail = '已超过直接下载上限，请缩小导出范围后重试。'
   const problem = new Blob([JSON.stringify({ status: 422, error: 'export_capacity_exceeded', detail })], { type: 'application/problem+json' })
   state.post.mockImplementation(async (url, body) => {
     if (url.includes('/prepare/')) return prepared(body, 'SYNC')
     throw { response: { status: 422, data: problem } }
   })
   const wrapper = mountView()
   await button(wrapper, '导出示例数据').trigger('click')
   await vi.waitFor(() => expect(state.error).toHaveBeenCalledWith(detail))
   expect(URL.createObjectURL).not.toHaveBeenCalled()
 })
 it('prepares fixed identity then commits only immutable server identities',async()=>{respond('ASYNC', {taskId:job,subjectId:'7',scopeType:'TENANT',scopeId:'11'});const w=mountView();await button(w,'导出示例数据').trigger('click');await flush();await flush();expect(state.post).toHaveBeenCalledTimes(2);const [url,body,config]=state.post.mock.calls[0];expect(url).toBe('/export/prepare/async');expect(body).toMatchObject({delivery:'AUTO',expectedActorId:'7',expectedScopeType:'TENANT',expectedScopeId:'11'});expect(body.request.sheets[0]).toMatchObject({dataset:'demo_export_usage',filters:{billable:true},aggregate:null,options:{}});expect(config.signal).toBeInstanceOf(AbortSignal);expect(state.post.mock.calls[1][0]).toBe('/export/async');expect(state.post.mock.calls[1][1]).toEqual({previewId:job,commandId:body.commandId});expect(state.success).toHaveBeenCalledOnce()})
 it('rejects foreign receipt without success',async()=>{respond('ASYNC', {taskId:job,subjectId:'8',scopeType:'TENANT',scopeId:'11'});const w=mountView();await button(w,'导出示例数据').trigger('click');await flush();await flush();expect(state.success).not.toHaveBeenCalled();expect(state.error).toHaveBeenCalledWith(expect.stringContaining('身份或作用域不一致'))})
 it('same permission version actor change while preparing prevents commit',async()=>{let resolve!:(r:any)=>void;state.post.mockImplementation(()=>new Promise(r=>resolve=r));const w=mountView();await button(w,'导出示例数据').trigger('click');const body=state.post.mock.calls[0][1];state.user.value={...state.user.value,id:'8',userId:'8'};await nextTick();resolve(prepared(body,'ASYNC'));await flush();await flush();expect(state.post).toHaveBeenCalledOnce();expect(state.success).not.toHaveBeenCalled();expect(state.error).not.toHaveBeenCalled()})
 it.each([
   { changes: { nickname: 'Updated' }, cancels: false },
   { changes: { activeScopeId: '12' }, cancels: true },
   { changes: { permissionsVersion: 'pv2' }, cancels: true },
   { changes: { authorities: [] }, cancels: true },
 ])('handles a session refresh during synchronous export ($changes)', async ({ changes, cancels }) => {
   state.user.value = { ...state.user.value, authorities: ['export'] }
   let complete!: (file: Blob) => void
   state.post.mockImplementation(async (url, body) => url.includes('/prepare/')
     ? prepared(body, 'SYNC')
     : new Promise<Blob>(resolve => { complete = resolve }))
   const wrapper = mountView()
   await button(wrapper, '导出示例数据').trigger('click')
   await vi.waitFor(() => expect(state.post).toHaveBeenCalledTimes(2))
   const signal = state.post.mock.calls[1][2].signal as AbortSignal
   state.user.value = { ...state.user.value, ...changes }
   expect(signal.aborted).toBe(cancels)
   complete(new Blob(['xlsx']))
   await flush()
   await flush()
   expect(URL.createObjectURL).toHaveBeenCalledTimes(cancels ? 0 : 1)
 })
 it('sync commits preview then revokes downloaded browser blob',async()=>{respond('SYNC', new Blob(['xlsx']));const w=mountView();await button(w,'导出示例数据').trigger('click');await flush();await flush();expect(state.post.mock.calls[0][0]).toBe('/export/prepare/async');expect(state.post.mock.calls[1][0]).toBe('/export/sync');expect(URL.createObjectURL).toHaveBeenCalledOnce();expect(URL.revokeObjectURL).not.toHaveBeenCalled();await vi.waitFor(()=>expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:owned'), {timeout:2000})})
 it('duplicate clicks create only one pending preparation',async()=>{state.post.mockImplementation(()=>new Promise(()=>{}));const w=mountView();await button(w,'导出示例数据').trigger('click');await button(w,'导出示例数据').trigger('click');expect(state.post).toHaveBeenCalledOnce()})
 it('unmount during preparation prevents commit',async()=>{let resolve!:(r:any)=>void;state.post.mockImplementation(()=>new Promise(r=>resolve=r));const w=mountView();await button(w,'导出示例数据').trigger('click');const body=state.post.mock.calls[0][1];w.unmount();resolve(prepared(body,'SYNC'));await flush();await flush();expect(state.post).toHaveBeenCalledOnce();expect(URL.createObjectURL).not.toHaveBeenCalled()})
})

describe('same-context export projection recheck', () => {
 function mountWithProjection() {
   const available = ref(true)
   const checking = ref(false)
   let complete!: (file: Blob) => void
   state.post.mockImplementation(async (url, body) => url.includes('/prepare/')
     ? prepared(body, 'SYNC')
     : new Promise<Blob>(resolve => { complete = resolve }))
   const wrapper = mount(defineComponent({
     setup() {
       const { submit } = useExportAction(state.user, () => available.value, () => checking.value)
       return () => h('button', {
         onClick: () => submit(() => ({}), 'owned.xlsx', vi.fn()),
       }, '导出')
     },
   }))
   wrappers.push(wrapper)
   const click = () => wrapper.get('button').trigger('click')
   const start = async () => {
     await click()
     await vi.waitFor(() => expect(state.post).toHaveBeenCalledTimes(2))
     return state.post.mock.calls[1][2].signal as AbortSignal
   }
   const recheck = () => {
     // The projection invalidates its visible keys before it marks the refresh pending.
     available.value = false
     checking.value = true
   }
   const arrive = async () => {
     complete(new Blob(['xlsx']))
     await flush()
     await flush()
     expect(URL.createObjectURL).not.toHaveBeenCalled()
   }
   return { wrapper, available, checking, click, start, recheck, arrive }
 }

 it('keeps the request through a refresh and waits for confirmation before saving', async () => {
   const { available, checking, start, recheck, arrive } = mountWithProjection()
   const signal = await start()
   recheck()
   await nextTick()
   expect(signal.aborted).toBe(false)
   await arrive()

   available.value = true
   checking.value = false
   await vi.waitFor(() => expect(URL.createObjectURL).toHaveBeenCalledOnce())
   expect(state.success).toHaveBeenCalledWith('文件已开始下载')
 })

 it('aborts an in-flight or buffered result on confirmed loss of the action', async () => {
   const { checking, start, recheck, arrive } = mountWithProjection()
   const signal = await start()
   recheck()
   await nextTick()
   expect(signal.aborted).toBe(false)
   await arrive()

   checking.value = false
   await nextTick()
   expect(signal.aborted).toBe(true)
   expect(URL.createObjectURL).not.toHaveBeenCalled()
   expect(state.success).not.toHaveBeenCalled()
 })

 it('cancels synchronously on an identity change during the recheck', async () => {
   const { available, checking, start, recheck, arrive } = mountWithProjection()
   const signal = await start()
   recheck()
   await nextTick()
   expect(signal.aborted).toBe(false)

   state.user.value = { ...state.user.value, id: '8', userId: '8' }
   expect(signal.aborted).toBe(true)
   available.value = true
   checking.value = false
   await arrive()
   expect(state.success).not.toHaveBeenCalled()
 })

 it('does not start a new export while action visibility is being checked', async () => {
   const { checking, click } = mountWithProjection()
   checking.value = true
   await click()
   expect(state.post).not.toHaveBeenCalled()
 })

 it('cancels while waiting to save if it unmounts', async () => {
   const { wrapper, available, checking, start, recheck, arrive } = mountWithProjection()
   const signal = await start()
   recheck()
   await arrive()

   wrappers.splice(wrappers.indexOf(wrapper), 1)
   wrapper.unmount()
   expect(signal.aborted).toBe(true)
   available.value = true
   checking.value = false
   await flush()
   expect(URL.createObjectURL).not.toHaveBeenCalled()
 })
})
