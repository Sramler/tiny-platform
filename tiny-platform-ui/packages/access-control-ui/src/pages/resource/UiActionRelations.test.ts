import {mount,flushPromises} from '@vue/test-utils'
import {ref} from 'vue'
import {it,expect,vi} from 'vitest'
const api=vi.hoisted(()=>({getCarrierForEdit:vi.fn(),editCarrier:vi.fn()}))
vi.mock('../../api/carrier',()=>api)
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>({identityScopeKey:ref('actor'),context:ref('v1'),allows:()=>true,capture:()=>()=>true})}))
vi.mock('../../composables/resourcePresentation',()=>({useResourcePresentation:()=>({visible:()=>true})}))
import Page from './UiActionRelations.vue'
const slot={template:'<div><slot/></div>'}
const stubs={'a-descriptions':slot,'a-descriptions-item':slot,'a-tabs':{props:['activeKey'],template:'<div :data-active="activeKey"><slot/></div>'},'a-tab-pane':{props:['tab'],template:'<section :data-tab="tab"><slot/></section>'},'a-spin':slot,'a-alert':true,ApiDependencyEditor:true,ResourceForm:true,ResourceBusinessPermissions:true}
it('defaults an unbound resource to page association and stages before explicit save',async()=>{
 const resource={id:5,name:'button',title:'按钮',kind:'UI_ACTION',parentMenuId:null,enabled:true,tenantId:null} as any
 api.getCarrierForEdit.mockResolvedValue(resource);api.editCarrier.mockResolvedValue(undefined)
 const wrapper=mount(Page,{props:{ownerId:5,resource},global:{stubs}});await flushPromises();expect(wrapper.find('[data-active]').attributes('data-active')).toBe('page')
 const state=(wrapper.vm.$ as any).setupState;state.stage({...resource,parentMenuId:9,pagePath:'/new'});expect(api.editCarrier).not.toHaveBeenCalled();await state.save();expect(api.editCarrier).toHaveBeenCalledWith('UI_ACTION',5,expect.objectContaining({parentMenuId:9}));wrapper.unmount()
})
it('keeps bound resources on the API association tab',async()=>{
 api.getCarrierForEdit.mockClear();const wrapper=mount(Page,{props:{ownerId:5,resource:{id:5,parentMenuId:9} as any},global:{stubs}});await flushPromises();expect(wrapper.find('[data-active]').attributes('data-active')).toBe('api');expect(api.getCarrierForEdit).not.toHaveBeenCalled();expect(wrapper.find('[data-tab="关联页面"]').exists()).toBe(true);expect(wrapper.find('[data-tab="业务权限"]').exists()).toBe(true);expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false);const state=(wrapper.vm.$ as any).setupState;state.section='page';expect(state.canBind).toBe(false);expect((wrapper.vm as any).footerEditor.canEdit).toBe(false);wrapper.unmount()
})
it('opens the read-only function reference tab with no save footer', async () => {
  const wrapper = mount(Page, {
    props: { ownerId: 5, resource: { id: 5, parentMenuId: 9 } as any },
    global: { stubs: { ...stubs, UiActionFunctionReferences: true } },
  })
  expect(wrapper.findComponent({ name: 'UiActionFunctionReferences' }).exists()).toBe(false)
  wrapper.getComponent(stubs['a-tabs']).vm.$emit('update:activeKey', 'references')
  await flushPromises()
  expect(wrapper.getComponent({ name: 'UiActionFunctionReferences' }).props('ownerId')).toBe(5)
  expect((wrapper.vm as any).footerEditor).toBeUndefined()
  wrapper.unmount()
})
