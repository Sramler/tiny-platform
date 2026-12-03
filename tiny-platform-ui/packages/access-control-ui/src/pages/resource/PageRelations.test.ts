import {mount,flushPromises} from '@vue/test-utils'
import {ref,nextTick} from 'vue'
import {Modal} from 'ant-design-vue'
import {beforeEach,expect,it,vi} from 'vitest'
const api=vi.hoisted(()=>({getCarrierForEdit:vi.fn(),editCarrier:vi.fn(),listCarriers:vi.fn()}))
const context=ref('v1'),identityScopeKey=ref('actor-platform'),allowed=ref(true)
vi.mock('../../api/carrier',()=>api)
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>({context,identityScopeKey,allows:()=>allowed.value,capture:()=>{const key=context.value;return()=>allowed.value&&context.value===key}})}))
vi.mock('../../composables/useUiActionProjection',()=>({useUiActionProjection:()=>({visible:()=>allowed.value})}))
import Page from './PageRelations.vue'
import Picker from './ExistingUiActionPicker.vue'
import {hasResourceDraft} from '../../composables/operationVerificationDrafts'
const row={id:5,kind:'UI_ACTION',name:'existing-button',title:'已有按钮',actionKey:'run',pagePath:'/old',parentMenuId:2,parentUiActionId:8,sort:1,enabled:true,presentationKind:'UI_ACTION'}
const stubs={'a-tabs':{template:'<div><slot/></div>'},'a-tab-pane':{template:'<div><slot/></div>'},'a-alert':{props:['message'],template:'<p>{{message}}</p>'},'a-space':{template:'<div><slot/></div>'},'a-button':{props:['disabled'],template:'<button :disabled="disabled"><slot/></button>'},'a-table':true,'a-drawer':{props:['open'],template:'<aside v-if="open"><slot/></aside>'},ApiDependencyEditor:true,ResourceBusinessPermissions:true,ResourceForm:{name:'ResourceForm',props:['value'],emits:['save'],template:'<div data-form>{{value.title}}</div>'},ExistingUiActionPicker:{name:'ExistingUiActionPicker',emits:['select'],template:'<div/>'}}
beforeEach(()=>{vi.restoreAllMocks();vi.clearAllMocks();vi.spyOn(Modal,'confirm').mockImplementation(()=>({destroy:vi.fn(),update:vi.fn()}) as any);context.value='v1';identityScopeKey.value='actor-platform';allowed.value=true;api.listCarriers.mockResolvedValue([]);api.getCarrierForEdit.mockResolvedValue(row);api.editCarrier.mockResolvedValue(undefined)})
it('confirms the source and target before staging a page migration, then persists only after save',async()=>{
 const wrapper=mount(Page,{props:{pageId:9,pagePath:'/new'},global:{stubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.addActionRow();expect(hasResourceDraft()).toBe(true);state.referenceId=state.pendingActionRows[0];await state.stageExisting(row)
 expect(state.drafts.size).toBe(0);expect(api.editCarrier).not.toHaveBeenCalled()
 const confirmation=vi.mocked(Modal.confirm).mock.calls[0]![0]!
 expect(confirmation.title).toBe('确认迁移资源所属页面')
 expect(confirmation.content).toContain('/old');expect(confirmation.content).toContain('/new');expect(confirmation.content).toContain('原所属页签将清除')
 await (confirmation.onOk as Function)()
 expect(state.pendingActionRows).toEqual([]);expect(state.drafts.get(5)).toMatchObject({...row,parentMenuId:9,pagePath:'/new',parentUiActionId:null});expect(api.editCarrier).not.toHaveBeenCalled()
 await state.saveRelations();expect(api.editCarrier).toHaveBeenCalledWith('UI_ACTION',5,expect.objectContaining({parentMenuId:9,pagePath:'/new'}));expect(state.drafts.size).toBe(0)
 wrapper.unmount();expect(hasResourceDraft()).toBe(false)
})
it('keeps rejected drafts, does not delete persisted definitions, and clears drafts on identity change',async()=>{
 api.listCarriers.mockResolvedValue([row]);const wrapper=mount(Page,{props:{pageId:9,pagePath:'/new'},global:{stubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.actionSelection=[5];state.removeActionRows();expect(state.actions).toHaveLength(1);expect(api.editCarrier).not.toHaveBeenCalled()
 state.addActionRow();state.referenceId=state.pendingActionRows[0];await state.stageExisting(row);await (vi.mocked(Modal.confirm).mock.calls[0]![0]!.onOk as Function)();api.editCarrier.mockRejectedValueOnce({response:{status:409,data:{detail:'已有展示授权'}}});await state.saveRelations();expect(state.drafts.size).toBe(1)
 identityScopeKey.value='other-actor';context.value='v2';await nextTick();await flushPromises();expect(state.drafts.size).toBe(0);wrapper.unmount()
})
it('loads existing candidates and keeps search literal, without creating a resource',async()=>{
 api.listCarriers.mockResolvedValue([row])
 const wrapper=mount(Picker,{props:{pageId:9},global:{stubs}});await flushPromises()
 expect(api.listCarriers).toHaveBeenCalledWith('UI_ACTION',{keyword:undefined,limit:50,offset:0})
 const state=(wrapper.vm.$ as any).setupState;state.keyword='已有按钮';await state.load(0)
 expect(api.listCarriers).toHaveBeenLastCalledWith('UI_ACTION',expect.objectContaining({keyword:'已有按钮'}))
 state.select(5);expect(wrapper.emitted('select')![0]![0]).toEqual(row)
 allowed.value=false;await nextTick();state.select(5);expect(wrapper.emitted('select')).toHaveLength(1);wrapper.unmount()
})
it('keeps the current page details above both association tabs when the target changes',async()=>{
 const description={template:'<section><slot/></section>'}
 const wrapper=mount(Page,{props:{pageId:9,pagePath:'/first',pageInfo:{name:'first-page',title:'第一页',enabled:true}},global:{stubs:{...stubs,'a-descriptions':description,'a-descriptions-item':description}}})
 await flushPromises();expect(wrapper.text()).toContain('第一页');expect(wrapper.text()).toContain('/first')
 await wrapper.setProps({pageId:10,pagePath:'/second',pageInfo:{name:'second-page',title:'第二页',enabled:false}});await flushPromises()
 expect(wrapper.text()).toContain('第二页');expect(wrapper.text()).toContain('second-page');expect(wrapper.text()).toContain('/second');expect(wrapper.text()).toContain('停用');expect(wrapper.text()).not.toContain('第一页')
 expect(api.editCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it('does not stage a migration when confirmation is cancelled or its authorization context changed',async()=>{
 const wrapper=mount(Page,{props:{pageId:9,pagePath:'/new'},global:{stubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.addActionRow();state.referenceId=state.pendingActionRows[0];await state.stageExisting(row)
 expect(state.drafts.size).toBe(0);expect(state.pendingActionRows).toHaveLength(1)
 const confirmation=vi.mocked(Modal.confirm).mock.calls[0]![0]!
 context.value='changed';await nextTick();await (confirmation.onOk as Function)()
 expect(state.drafts.size).toBe(0);expect(api.editCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it('opens directory business permissions without creating page or API associations',async()=>{
 const wrapper=mount(Page,{props:{pageId:9,pagePath:'/system',pageInfo:{name:'system',title:'系统管理',type:0}},global:{stubs}})
 await flushPromises();const state=(wrapper.vm.$ as any).setupState
 expect(state.relationSection).toBe('business')
 expect(wrapper.findComponent({name:'ResourceBusinessPermissions'}).exists()).toBe(true)
 expect(wrapper.findComponent({name:'ApiDependencyEditor'}).exists()).toBe(false)
 expect(api.listCarriers).not.toHaveBeenCalled();expect(api.editCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it('keeps the entry access requirements independent and lets only the source own content associations', async () => {
  const wrapper = mount(Page, { props: { pageId: 9, pagePath: '/org/roles',
    pageInfo: { name: 'org-roles', title: '组织角色', type: 1, presentation: 'TAB',
      contentPage: { id: 4, title: '角色管理', url: '/system/role' } } }, global: { stubs } })
  await flushPromises()
  expect((wrapper.vm.$ as any).setupState.relationSection).toBe('business')
  expect(wrapper.text()).toContain('角色管理')
  expect(wrapper.text()).toContain('按钮、接口和跨模块使用在引用页面维护')
  expect(wrapper.findComponent({ name: 'ResourceBusinessPermissions' }).exists()).toBe(true)
  expect(wrapper.findComponent({ name: 'ApiDependencyEditor' }).exists()).toBe(false)
  expect(api.listCarriers).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('shows the module name and stable code for a reference and clears them when switching to a plain page', async () => {
  const pageInfo = { name: 'stewardship', title: '租户用户代管', type: 1 }
  const wrapper = mount(Page, {
    props: { pageId: 9, pagePath: '/platform/users/tenant-stewardship',
      pageInfo: { ...pageInfo, functionModule: { code: 'tenant-user-management', name: '租户用户管理', reference: true } } },
    global: { stubs },
  })
  await flushPromises()
  expect(wrapper.text()).toContain('独立页面 · 引用功能')
  expect(wrapper.text()).toContain('租户用户管理')
  expect(wrapper.get('code').text()).toBe('tenant-user-management')
  await wrapper.setProps({ pageId: 10, pagePath: '/other', pageInfo: { ...pageInfo, functionModule: null } })
  expect(wrapper.text()).toContain('独立页面')
  expect(wrapper.text()).not.toContain('tenant-user-management')
  expect(wrapper.text()).not.toContain('租户用户管理')
  wrapper.unmount()
})
