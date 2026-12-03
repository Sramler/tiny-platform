import {mount,flushPromises} from '@vue/test-utils'
import {ref,nextTick} from 'vue'
import {beforeEach,it,expect,vi} from 'vitest'
const api=vi.hoisted(()=>({menuList:vi.fn(),menuTreeAll:vi.fn(),updateMenu:vi.fn(),createMenu:vi.fn(),getMenusByParentId:vi.fn(),getMenuForEdit:vi.fn()}))
const actor=ref({userId:7,activeScopeType:'PLATFORM',activeTenantId:null,activeScopeId:null,permissionsVersion:'v1',authorities:['access:menu:list','access:menu:view','access:menu:edit','access:menu:create']})
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:actor}),initPromise:Promise.resolve()}))
vi.mock('@tiny-platform/ui-infrastructure/auth/runtimeIdentity',()=>({runtimeAuthorities:(value:typeof actor.value)=>value?.authorities??[]}))
vi.mock('@tiny-platform/access-control-ui/api/menu',()=>({...api,deleteMenu:vi.fn(),batchDeleteMenus:vi.fn()}))
vi.mock('ant-design-vue',()=>({message:{error:vi.fn(),warning:vi.fn(),success:vi.fn()},Modal:{confirm:vi.fn()}}))
const presentation = vi.hoisted(() => vi.fn((_path: { value: string }) => ({ visible: (key: string) => ['edit','create'].includes(key) })))
vi.mock('../../composables/useUiActionProjection', () => ({ useUiActionProjection: presentation }))
import Page from './Menu.vue'
const pass={template:'<div><slot /></div>'}
const stubs={
 'a-form':pass,'a-form-item':pass,'a-space':pass,'a-tooltip':pass,'a-tag':pass,'a-input':true,'a-select':true,'a-select-option':true,'a-checkbox':true,'a-popover':true,
 'a-button':{template:'<button @click="$emit(\'click\', $event)"><slot /></button>'},
 'a-table':{inheritAttrs:false,props:['dataSource'],template:'<div v-for="record in dataSource" :key="record.id"><slot name="bodyCell" :column="{dataIndex:\'action\'}" :record="record" /></div>'},
 'a-drawer':{props:['open'],template:'<aside v-if="open"><slot /></aside>'},'a-modal':true,VueDraggable:pass,
 MenuForm:{name:'MenuForm',props:['menuData','readReady'],emits:['submit'],template:'<div data-draft>{{menuData?.title}}<button @click="$emit(\'submit\',{id:menuData?.id,definition:{name:\'edited\',title:\'Edited\'}})">提交草稿</button></div>'},
 MenuRequirementsEditor:true,PageRelations:true,
}
const row={id:295,type:1,name:'users',title:'original',url:'/users'}
beforeEach(()=>{vi.clearAllMocks();actor.value={...actor.value,userId:7,permissionsVersion:'v1',authorities:['access:menu:list','access:menu:view','access:menu:edit','access:menu:create']};api.menuList.mockResolvedValue([row]);api.menuTreeAll.mockResolvedValue([row]);api.getMenusByParentId.mockResolvedValue([]);api.getMenuForEdit.mockResolvedValue(row)})
async function open(){const wrapper=mount(Page,{global:{stubs}});await flushPromises();await wrapper.findAll('button').find(button=>button.attributes('aria-label')==='编辑')!.trigger('click');await flushPromises();return wrapper}

it('can add the first route tab through the new-child button on an enabled standalone page', async () => {
  api.menuList.mockResolvedValue([{ ...row, leaf: true, enabled: true }])
  const wrapper = mount(Page, { global: { stubs } })
  await flushPromises()
  const add = wrapper.get('[aria-label="新增子资源"]')
  expect(add.attributes('disabled')).toBeUndefined()
  await add.trigger('click')
  await flushPromises()
  expect(wrapper.findComponent({ name: 'MenuForm' }).props('menuData')).toMatchObject({ type: 1, presentation: 'TAB' })
  wrapper.unmount()
})
it.each([
  { path: '/system/menu', alias: undefined },
  { path: '/governance/menus', alias: '/governance/menus' },
])('uses the authorized entry at $path for menu buttons', async ({ path, alias }) => {
  const wrapper = mount(Page, { props: { presentationPagePath: alias }, global: { stubs } })
  await flushPromises()
  expect(presentation.mock.calls.map(([entry]) => entry.value)).toEqual([path])
  expect(wrapper.findAll('button').some(button => button.attributes('aria-label') === '编辑')).toBe(true)
  wrapper.unmount()
})
it('keeps menu draft on snapshot refresh and current PBAC confirmation without replacing it',async()=>{const wrapper=await open();const before=wrapper.findComponent({name:'MenuForm'}).props('menuData');api.getMenuForEdit.mockResolvedValue({...row,title:'new server value'});actor.value={...actor.value,permissionsVersion:'v2'};await nextTick();await flushPromises();expect(wrapper.findComponent({name:'MenuForm'}).props('menuData')).toBe(before);expect(wrapper.findComponent({name:'MenuForm'}).props('readReady')).toBe(true);wrapper.unmount()})
it('blocks draft submission on failed verification and clears it on current PBAC read denial',async()=>{const wrapper=await open();api.getMenuForEdit.mockRejectedValue(Error('offline'));actor.value={...actor.value,permissionsVersion:'v2'};await nextTick();await flushPromises();expect(wrapper.find('[data-draft]').exists()).toBe(true);expect(wrapper.findComponent({name:'MenuForm'}).props('readReady')).toBe(false);await wrapper.findAll('button').find(button=>button.text()==='提交草稿')!.trigger('click');expect(api.updateMenu).not.toHaveBeenCalled();api.getMenuForEdit.mockRejectedValue({response:{status:403}});actor.value={...actor.value,permissionsVersion:'v3'};await nextTick();await flushPromises();expect(wrapper.find('[data-draft]').exists()).toBe(false);wrapper.unmount()})
it('clears a menu draft on account switch and rejects a late read',async()=>{const wrapper=await open();let resolve!:(value:unknown)=>void;api.getMenuForEdit.mockReturnValueOnce(new Promise(done=>{resolve=done}));actor.value={...actor.value,permissionsVersion:'v2'};await nextTick();await flushPromises();actor.value={...actor.value,userId:8};await nextTick();resolve([row]);await flushPromises();expect(wrapper.find('[data-draft]').exists()).toBe(false);wrapper.unmount()})
