import {mount,flushPromises} from '@vue/test-utils'
import {ref,nextTick} from 'vue'
import {beforeEach,describe,it,expect,vi} from 'vitest'
const api=vi.hoisted(()=>({menuTreeAll:vi.fn(),updateMenu:vi.fn(),listCarriers:vi.fn(),getCarrier:vi.fn(),editCarrier:vi.fn()}))
const identityScopeKey=ref('actor:platform'), context=ref('v1'), menuAllowed=ref(true), actionAllowed=ref(true)
vi.mock('../../api/menu',()=>({menuTreeAll:api.menuTreeAll,updateMenu:api.updateMenu}))
vi.mock('../../api/carrier',()=>({listCarriers:api.listCarriers,getCarrier:api.getCarrier,editCarrier:api.editCarrier}))
vi.mock('../../composables/useMenuAuthorization',()=>({useMenuAuthorization:()=>({context,identityScopeKey,allows:()=>menuAllowed.value,capture:()=>{const previous=context.value;return()=>menuAllowed.value&&previous===context.value}})}))
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>({context,identityScopeKey,allows:()=>actionAllowed.value,capture:()=>{const previous=context.value;return()=>actionAllowed.value&&previous===context.value}})}))
import Page from './ResourceHierarchy.vue'
const stubs={
 'a-space':{template:'<div><slot /></div>'},'a-input':true,'a-tag':{template:'<span><slot /></span>'},
 'a-button':{emits:['click'],template:'<button @click="$emit(\'click\')"><slot /></button>'},
 'a-alert':{props:['message'],template:'<p role="alert">{{message}}</p>'},
 'a-table':{props:['dataSource','columns'],template:`<div><article v-for="page in dataSource" :key="page.key" :data-key="page.key">{{page.title}} {{page.resourceType}}<slot name="bodyCell" :column="{key:'operations'}" :record="page" /><section v-for="tab in page.children" :key="tab.key" :data-key="tab.key">{{tab.title}} {{tab.resourceType}}<slot name="bodyCell" :column="{key:'operations'}" :record="tab" /><section v-for="button in tab.children" :key="button.key" :data-key="button.key">{{button.title}} {{button.resourceType}}<slot name="bodyCell" :column="{key:'operations'}" :record="button" /></section></section></article></div>`},
 'a-drawer':{props:['open'],template:'<aside v-if="open"><slot /></aside>'},
 MenuForm:{name:'MenuForm',props:['menuData','readReady'],template:'<div data-menu-form />'},
 ResourceForm:{name:'ResourceForm',props:['value'],template:'<div data-action-form />'},
 ApiDependencyEditor:{name:'ApiDependencyEditor',props:['owner','ownerId'],template:'<div data-dependencies />'},
 MenuRequirementsEditor:true,CarrierRequirementsEditor:true,PageRelations:true,
}
const tab={id:'7',kind:'UI_ACTION',title:'平台用户',name:'platform-users',presentationKind:'TAB',enabled:true,parentMenuId:'7',parentUiActionId:null,pagePath:'/users'}
const button={...tab,id:'8',title:'新增',name:'create',presentationKind:'UI_ACTION',parentUiActionId:'7'}
function setup(){return mount(Page,{global:{stubs}})}
function click(wrapper:ReturnType<typeof setup>,key:string,label:string){const target=wrapper.find(`[data-key="${key}"]`).findAll('button').find(node=>node.text()===label);expect(target).toBeDefined();return target!.trigger('click')}
beforeEach(()=>{vi.clearAllMocks();context.value='v1';identityScopeKey.value='actor:platform';menuAllowed.value=true;actionAllowed.value=true;api.menuTreeAll.mockResolvedValue([{id:'7',title:'用户治理',name:'users',type:1,url:'/users',enabled:true}]);api.listCarriers.mockResolvedValue([tab,button]);api.getCarrier.mockResolvedValue(button)})
describe('read-only resource hierarchy',()=>{
 it('shows one expand/collapse toggle matching the current tree state',async()=>{
  const wrapper=setup();await flushPromises()
  const toggles=()=>wrapper.findAll('button').filter(button=>['全部展开','全部收起'].includes(button.text()))
  expect(toggles()).toHaveLength(1)
  expect(toggles()[0]!.text()).toBe('全部收起')
  await toggles()[0]!.trigger('click')
  expect(toggles()).toHaveLength(1)
  expect(toggles()[0]!.text()).toBe('全部展开')
  await toggles()[0]!.trigger('click')
  expect(toggles()[0]!.text()).toBe('全部收起')
  wrapper.unmount()
 })
 it('does not duplicate the workspace tag refresh action',async()=>{
  const wrapper=setup();await flushPromises()
  expect(wrapper.find('button[aria-label="刷新"]').exists()).toBe(false)
  expect(wrapper.findAll('button').some(button=>['刷新','重新读取'].includes(button.text()))).toBe(false)
  wrapper.unmount()
 })
 it('shows resource types without an operation column or row actions',async()=>{const wrapper=setup();await flushPromises();const table=wrapper.findComponent(stubs['a-table']);expect(table.props('columns').some((column:{key?:string})=>column.key==='operations')).toBe(false);expect(wrapper.find('[data-key="UI_ACTION:7"]').text()).toContain('平台用户 页签');expect(wrapper.find('[data-key="UI_ACTION:8"]').text()).toContain('新增 按钮');expect(wrapper.find('[data-key="MENU:7"]').findAll('button')).toHaveLength(0);expect(api.getCarrier).not.toHaveBeenCalled();wrapper.unmount()})
 it('does not read without permission and independently restricts action reads',async()=>{menuAllowed.value=false;const wrapper=setup();await flushPromises();expect(api.menuTreeAll).not.toHaveBeenCalled();menuAllowed.value=true;actionAllowed.value=false;context.value='v2';await nextTick();await flushPromises();expect(api.listCarriers).not.toHaveBeenCalled();expect(wrapper.text()).toContain('仅显示可读取的目录与页面');wrapper.unmount()})
 it('never shows a partial action batch as complete',async()=>{api.listCarriers.mockResolvedValueOnce(Array.from({length:100},(_,index)=>({...button,id:String(index+100),title:'partial-action'}))).mockRejectedValueOnce(Error('offline'));const wrapper=setup();await flushPromises();expect(wrapper.find('[role="alert"]').text()).toContain('未将部分结果视为完整资源');expect(wrapper.text()).not.toContain('partial-action');wrapper.unmount()})
 it('clears displayed resources when identity changes',async()=>{const wrapper=setup();await flushPromises();identityScopeKey.value='other:platform';await nextTick();expect(wrapper.find('[data-key="MENU:7"]').exists()).toBe(false);wrapper.unmount()})
})
