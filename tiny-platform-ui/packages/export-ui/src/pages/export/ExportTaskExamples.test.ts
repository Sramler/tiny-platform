import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
const state=vi.hoisted(()=>({user:null as any,post:vi.fn(),success:vi.fn(),error:vi.fn(),info:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:{post:state.post}}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:state.user})}))
vi.mock('ant-design-vue',()=>({Modal:{info:state.info},message:{success:state.success,error:state.error}}))
import View from './ExportTaskExamples.vue'
const Passthrough=defineComponent({template:'<div><slot/></div>'});const Button=defineComponent({emits:['click'],template:'<button @click="$emit(\'click\')"><slot/></button>'})
const wrappers:any[]=[]
function mountView(){const wrapper=mount(View,{global:{stubs:Object.fromEntries([...['a-typography-title','a-typography-paragraph','a-tag','a-descriptions','a-descriptions-item','a-space','a-alert'].map(n=>[n,Passthrough]),['a-button',Button]])}});wrappers.push(wrapper);return wrapper}
async function flush(){await Promise.resolve();await nextTick();await Promise.resolve()}
function button(wrapper:any,text:string){return wrapper.findAll('button').find((b:any)=>b.text().includes(text))!}
beforeEach(()=>{vi.clearAllMocks();state.user=ref({id:'7',userId:'7',activeScopeType:'TENANT',activeScopeId:'11',permissionsVersion:'pv1'});vi.stubGlobal('URL',{createObjectURL:vi.fn(()=> 'blob:owned'),revokeObjectURL:vi.fn()});vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{})})
afterEach(()=>{for(const w of wrappers.splice(0))w.unmount();vi.unstubAllGlobals()})
const job='12345678-1234-1234-1234-123456789abc'
function prepared(body:any,mode:string){return {previewId:job,commandId:body.commandId,mode,inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60_000).toISOString()}}
function respond(result:any){state.post.mockImplementation(async(url:string,body:any)=>url.includes('/prepare/')?prepared(body,url.endsWith('sync')&&!url.endsWith('async')?'SYNC':'ASYNC'):result)}
describe('native export examples',()=>{
 it('prepares fixed identity then commits only immutable server identities',async()=>{respond({taskId:job,subjectId:'7',scopeType:'TENANT',scopeId:'11'});const w=mountView();await button(w,'发起异步导出任务').trigger('click');await flush();await flush();expect(state.post).toHaveBeenCalledTimes(2);const [url,body,config]=state.post.mock.calls[0];expect(url).toBe('/export/prepare/async');expect(body).toMatchObject({expectedActorId:'7',expectedScopeType:'TENANT',expectedScopeId:'11'});expect(body.request.sheets[0]).toMatchObject({dataset:'demo_export_usage',filters:{billable:true},aggregate:null,options:{}});expect(config.signal).toBeInstanceOf(AbortSignal);expect(state.post.mock.calls[1][0]).toBe('/export/async');expect(state.post.mock.calls[1][1]).toEqual({previewId:job,commandId:body.commandId});expect(state.success).toHaveBeenCalledOnce()})
 it('rejects foreign receipt without success',async()=>{respond({taskId:job,subjectId:'8',scopeType:'TENANT',scopeId:'11'});const w=mountView();await button(w,'发起异步导出任务').trigger('click');await flush();await flush();expect(state.success).not.toHaveBeenCalled();expect(state.error).toHaveBeenCalledWith(expect.stringContaining('身份或作用域不一致'))})
 it('same permission version actor change while preparing prevents commit',async()=>{let resolve!:(r:any)=>void;state.post.mockImplementation(()=>new Promise(r=>resolve=r));const w=mountView();await button(w,'发起异步导出任务').trigger('click');const body=state.post.mock.calls[0][1];state.user.value={...state.user.value,id:'8',userId:'8'};await nextTick();resolve(prepared(body,'ASYNC'));await flush();await flush();expect(state.post).toHaveBeenCalledOnce();expect(state.success).not.toHaveBeenCalled();expect(state.error).not.toHaveBeenCalled()})
 it('sync commits preview then revokes downloaded browser blob',async()=>{respond(new Blob(['xlsx']));const w=mountView();await button(w,'发起同步导出').trigger('click');await flush();await flush();expect(state.post.mock.calls[0][0]).toBe('/export/prepare/sync');expect(state.post.mock.calls[1][0]).toBe('/export/sync');expect(URL.createObjectURL).toHaveBeenCalledOnce();expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:owned')})
 it('duplicate clicks create only one pending preparation',async()=>{state.post.mockImplementation(()=>new Promise(()=>{}));const w=mountView();await button(w,'发起异步导出任务').trigger('click');await button(w,'发起异步导出任务').trigger('click');expect(state.post).toHaveBeenCalledOnce()})
 it('unmount during preparation prevents commit',async()=>{let resolve!:(r:any)=>void;state.post.mockImplementation(()=>new Promise(r=>resolve=r));const w=mountView();await button(w,'发起同步导出').trigger('click');const body=state.post.mock.calls[0][1];w.unmount();resolve(prepared(body,'SYNC'));await flush();await flush();expect(state.post).toHaveBeenCalledOnce();expect(URL.createObjectURL).not.toHaveBeenCalled()})
})
