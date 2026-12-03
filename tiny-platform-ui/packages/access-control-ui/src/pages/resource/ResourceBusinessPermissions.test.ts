import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'

const api=vi.hoisted(()=>({getMenuRequirements:vi.fn(),replaceMenuRequirements:vi.fn(),getCarrierRequirements:vi.fn(),replaceCarrierRequirements:vi.fn(),getPermissionOptions:vi.fn()}))
vi.mock('../../api/menu',()=>api)
vi.mock('../../api/carrier',()=>api)
vi.mock('../../api/permission',()=>api)
const context=ref('v1'),identityScopeKey=ref('platform-1'),read=ref(true),write=ref(true)
const allows=(verb:string)=>verb==='requirements:change'?write.value:read.value
const authorization=()=>({context,identityScopeKey,allows:(...args:string[])=>allows(args.at(-1)!),capture:(...args:string[])=>{const key=context.value;return()=>key===context.value&&allows(args.at(-1)!)}})
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>authorization()}))
vi.mock('../../composables/useMenuAuthorization',()=>({useMenuAuthorization:()=>authorization()}))
vi.mock('ant-design-vue',()=>({message:{success:vi.fn()},Modal:{confirm:vi.fn()}}))
import Editor from './ResourceBusinessPermissions.vue'
const slot={template:'<div><slot /></div>'}
const stubs={'a-spin':slot,'a-space':slot,'a-alert':{props:['message'],template:'<p>{{message}}</p>'},'a-select':true,'a-textarea':true,'a-input-number':true,'a-checkbox':true,'a-button':{props:['disabled'],emits:['click'],template:'<button :disabled="disabled" @click="$emit(\'click\')"><slot/></button>'},HttpResourceAttributesPanel:true}
const rows=[{requiredPermissionId:1,group:0,negated:false,fixedGrantCondition:'{"kind":"constant","value":false}'},{requiredPermissionId:2,group:0,negated:true}]
beforeEach(()=>{vi.clearAllMocks();context.value='v1';identityScopeKey.value='platform-1';read.value=true;write.value=true;api.getMenuRequirements.mockResolvedValue({revision:'7',values:rows});api.getCarrierRequirements.mockResolvedValue({revision:'7',values:rows.map(({fixedGrantCondition,...row})=>row)});api.replaceMenuRequirements.mockResolvedValue(undefined);api.replaceCarrierRequirements.mockResolvedValue(undefined)})
const mountEditor=(kind:'MENU'|'UI_ACTION'|'API_ENDPOINT'='MENU')=>mount(Editor,{props:{kind,resourceId:9},global:{stubs}})
async function removeSecond(wrapper:ReturnType<typeof mountEditor>){await wrapper.find('input[aria-label="选择第 2 行"]').setValue(true);await wrapper.findAll('button').find(button=>button.text()==='删行')!.trigger('click')}
it('keeps groups, negation and fixed conditions on the separate versioned menu configuration',async()=>{
 const wrapper=mountEditor();await flushPromises();expect(api.replaceMenuRequirements).not.toHaveBeenCalled()
 await removeSecond(wrapper);await (wrapper.vm as any).footerEditor.save()
 expect(api.replaceMenuRequirements).toHaveBeenCalledWith(9,{expectedRevision:'7',values:[rows[0]]})
 expect(api.replaceCarrierRequirements).not.toHaveBeenCalled();wrapper.unmount()
})
it.each(['UI_ACTION','API_ENDPOINT'] as const)('saves %s requirements through its own governance endpoint',async kind=>{
 const wrapper=mountEditor(kind);await flushPromises();await removeSecond(wrapper);await (wrapper.vm as any).footerEditor.save()
 expect(api.replaceCarrierRequirements).toHaveBeenCalledWith(kind,9,{expectedRevision:'7',values:[{requiredPermissionId:1,group:0,negated:false}]})
 expect(api.replaceMenuRequirements).not.toHaveBeenCalled();wrapper.unmount()
})
it('retains configuration draft after 428 and verifies without submitting automatically',async()=>{
 const wrapper=mountEditor();await flushPromises();await removeSecond(wrapper)
 api.replaceMenuRequirements.mockRejectedValueOnce({response:{status:428}})
 await (wrapper.vm as any).footerEditor.save();expect(wrapper.text()).toContain('再次手动保存')
 window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed'));await flushPromises()
 expect(api.replaceMenuRequirements).toHaveBeenCalledTimes(1)
 expect((wrapper.vm as any).footerEditor.readReady).toBe(true)
 await (wrapper.vm as any).footerEditor.save();expect(api.replaceMenuRequirements).toHaveBeenCalledTimes(2);wrapper.unmount()
})
it('keeps conflicting draft and blocks another write until reload',async()=>{
 const wrapper=mountEditor();await flushPromises();await removeSecond(wrapper);api.replaceMenuRequirements.mockRejectedValueOnce({response:{status:409}})
 await (wrapper.vm as any).footerEditor.save();expect(wrapper.text()).toContain('草稿已保留');expect((wrapper.vm as any).footerEditor.readReady).toBe(false)
 await (wrapper.vm as any).footerEditor.save();expect(api.replaceMenuRequirements).toHaveBeenCalledTimes(1);wrapper.unmount()
})
it.each(['MENU','UI_ACTION','API_ENDPOINT'] as const)('keeps the %s requirement draft after a local 400 until manual resubmission',async kind=>{
 const wrapper=mountEditor(kind);await flushPromises();await removeSecond(wrapper)
 const writeApi=kind==='MENU'?api.replaceMenuRequirements:api.replaceCarrierRequirements
 const readApi=kind==='MENU'?api.getMenuRequirements:api.getCarrierRequirements
 const detail='接口补充访问要求与实际执行检查不一致；请保留完整前置条件'
 // The request interceptor retains the Axios Error and copies ProblemDetail.detail into its message.
 writeApi.mockRejectedValueOnce(Object.assign(new Error(detail),{response:{status:400,data:{detail}}}))
 await (wrapper.vm as any).footerEditor.save();await flushPromises()
 expect(wrapper.text()).toContain(detail)
 expect(wrapper.findAll('.requirement-row')).toHaveLength(1)
 expect((wrapper.vm as any).footerEditor.readReady).toBe(true)
 expect((wrapper.vm as any).footerEditor.saving).toBe(false)
 expect(readApi).toHaveBeenCalledTimes(1)
 expect(writeApi).toHaveBeenCalledTimes(1)
 const rejectedCommand=writeApi.mock.calls[0]!.at(-1)
 expect(rejectedCommand).toEqual({expectedRevision:'7',values:[kind==='MENU'?rows[0]:{requiredPermissionId:1,group:0,negated:false}]})
 // Even a later verification completion may only revalidate the read, never replay the write.
 window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed'));await flushPromises()
 expect(readApi).toHaveBeenCalledTimes(2);expect(writeApi).toHaveBeenCalledTimes(1)
 expect(wrapper.findAll('.requirement-row')).toHaveLength(1)
 await (wrapper.vm as any).footerEditor.save()
 expect(writeApi).toHaveBeenCalledTimes(2)
 expect(writeApi.mock.calls[1]!.at(-1)).toEqual(rejectedCommand)
 wrapper.unmount()
})
it('does not use attribute edit permission in place of requirements governance',async()=>{
 write.value=false;const wrapper=mountEditor();await flushPromises();expect(wrapper.text()).not.toContain('保存业务权限');await (wrapper.vm as any).footerEditor.save();expect(api.replaceMenuRequirements).not.toHaveBeenCalled()
 read.value=false;await flushPromises();expect(wrapper.text()).toContain('无权读取');expect(wrapper.find('table').exists()).toBe(false);wrapper.unmount()
})
it('makes embedded fields readonly throughout an in-flight save',async()=>{
 let complete!:()=>void;api.replaceMenuRequirements.mockReturnValueOnce(new Promise<void>(resolve=>{complete=resolve}))
 const wrapper=mountEditor();await flushPromises();await removeSecond(wrapper)
 const saving=(wrapper.vm as any).footerEditor.save();await flushPromises()
 const embedded=wrapper.findComponent({name:'MenuRequirementsEditor'})
 expect(embedded.props('readonly')).toBe(true)
 expect((embedded.vm as any).canEdit).toBe(false)
 complete();await saving;wrapper.unmount()
})
