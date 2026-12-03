import { mount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api=vi.hoisted(()=>({read:vi.fn(),save:vi.fn(),list:vi.fn(),tree:vi.fn()}))
const context=ref('v1'),identityScopeKey=ref('actor-platform'),allowed=ref(true)
vi.mock('../../api/menuUsageReferences',()=>({getMenuUsageReferences:api.read,saveMenuUsageReferences:api.save}))
vi.mock('../../api/carrier',()=>({listCarriers:api.list}))
vi.mock('../../api/menu',()=>({menuTreeAll:api.tree}))
vi.mock('../../composables/useMenuAuthorization',()=>({useMenuAuthorization:()=>({context,identityScopeKey,allows:()=>allowed.value,capture:()=>{const original=context.value;return()=>allowed.value&&context.value===original}})}))
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>({allows:()=>allowed.value,capture:()=>{const original=context.value;return()=>allowed.value&&context.value===original}})}))
vi.mock('../../composables/resourcePresentation',()=>({useResourcePresentation:()=>({visible:()=>true})}))
import Component from './MenuUsageReferences.vue'
const endpoint={id:21,kind:'API_ENDPOINT',tenantId:null,name:'reference-api',title:'参照查询',uri:'/reference/options',method:'GET',enabled:true}
const target={id:2,type:1,title:'目标页面',name:'target',url:'/target',enabled:true}
const reference={targetMenuId:'2',apiEndpointId:'21',usage:'REFERENCE_PICKER'}
const stubs={'a-alert':{props:['message'],template:'<p>{{message}}</p>'},'a-spin':{template:'<div><slot/></div>'},'a-space':{template:'<div><slot/></div>'},'a-button':{props:['disabled'],template:'<button :disabled="disabled"><slot/></button>'},'a-table':true,'a-modal':{props:['open'],template:'<div v-if="open"><slot/></div>'},'a-form':{template:'<div><slot/></div>'},'a-form-item':{template:'<div><slot/></div>'},'a-select':true,'a-input':true}
beforeEach(()=>{
 vi.clearAllMocks();context.value='v1';identityScopeKey.value='actor-platform';allowed.value=true
 api.read.mockResolvedValue({revision:'1',references:[],targets:[target],endpoints:[endpoint],candidates:[reference],sources:[],incoming:[]});api.save.mockResolvedValue(undefined)
 api.list.mockResolvedValue([endpoint]);api.tree.mockResolvedValue([target])
})
it('stages an existing page and reference API without changing ownership or writing until manual save',async()=>{
 const w=mount(Component,{props:{pageId:1},global:{stubs}});await flushPromises()
 const state=(w.vm.$ as any).setupState
 await state.search(0);state.targetId='2';state.chosenApi=[21];state.stage()
 expect(state.rows).toEqual([reference]);expect(api.save).not.toHaveBeenCalled()
 api.read.mockResolvedValueOnce({revision:'2',references:[reference],targets:[target],endpoints:[endpoint],candidates:[reference],sources:[],incoming:[]})
 await state.save();expect(api.save).toHaveBeenCalledWith(1,'1',[reference]);expect(state.dirty).toBe(false)
 expect(state.rows).toEqual([reference]);expect(state.saving).toBe(false)
 state.selectRows(['2:21:REFERENCE_PICKER']);state.removeChecked()
 expect(state.dirty).toBe(true);expect(state.rows).toEqual([]);w.unmount()
})
it('removes only the selected usage registration and preserves a rejected draft',async()=>{
 api.read.mockResolvedValue({revision:'3',references:[reference],targets:[target],endpoints:[endpoint],candidates:[reference],sources:[],incoming:[]})
 const w=mount(Component,{props:{pageId:1},global:{stubs}});await flushPromises();const state=(w.vm.$ as any).setupState
 state.selectRows(['2:21:REFERENCE_PICKER']);state.removeChecked()
 expect(state.rows).toEqual([]);expect(api.save).not.toHaveBeenCalled()
 api.save.mockRejectedValueOnce({response:{status:409,data:{detail:'登记已变更'}}});await state.save()
 expect(state.rows).toEqual([]);expect(state.snapshot.revision).toBe('3');expect(state.dirty).toBe(true)
 expect(w.text()).toContain('登记已变更');w.unmount()
})
it('refuses non-GET candidates, duplicates and saves after identity changes',async()=>{
 const w=mount(Component,{props:{pageId:1},global:{stubs}});await flushPromises();const state=(w.vm.$ as any).setupState
 state.candidates=[{...endpoint,method:'POST'}];state.targetId='2';state.chosenApi=[21];state.stage();expect(state.rows).toEqual([])
 state.candidates=[endpoint];state.stage();state.targetId='2';state.chosenApi=[21];state.stage()
 expect(state.rows).toHaveLength(1);expect(state.candidateError).toContain('已在草稿')
 identityScopeKey.value='other-actor';context.value='v2';await nextTick();await flushPromises()
 expect(state.rows).toEqual([]);expect(api.save).not.toHaveBeenCalled();w.unmount()
})
