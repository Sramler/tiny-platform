import { mount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ getApiDependents: vi.fn() }))
const menus = vi.hoisted(() => ({ menuTreeAll: vi.fn() }))
vi.mock('../../api/menu', () => menus)
const context = ref('v1'), permitted = ref(true)
vi.mock('../../api/apiDependencies', () => api)
vi.mock('../../composables/useCarrierAuthorization', () => ({ useCarrierAuthorization: () => ({ context,allows:()=>permitted.value,
  capture: () => { const original = context.value; return () => permitted.value && original === context.value },
}) }))
vi.mock('../../composables/useMenuAuthorization',()=>({useMenuAuthorization:()=>({allows:()=>permitted.value,capture:()=>()=>permitted.value})}))
import ApiDependents from './ApiDependents.vue'
const stubs = {
  ResourceBusinessPermissions:{name:'ResourceBusinessPermissions',props:['kind','resourceId','endpoint'],template:'<div data-business />'},
  'a-descriptions': { template: '<div><slot /></div>' }, 'a-descriptions-item': { template: '<div><slot /></div>' },
  'a-alert': { props: ['message'], template: '<div>{{ message }}</div>' },
  'a-button': { emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>' },
  'a-table': { props: ['dataSource', 'columns', 'rowKey'], template: '<div><div v-for="row in dataSource" :key="rowKey(row)">{{ row.title }}<span v-for="col in columns" :key="col.key || col.dataIndex"><slot name="bodyCell" :column="col" :record="row" /></span></div><slot v-if="!dataSource.length" name="emptyText" /></div>' },
}
const endpoint = { id: 5, kind: 'API_ENDPOINT' as const, method: 'GET', uri: '/platform/users/{id}', name: 'detail', title: '详情', enabled: true, tenantId: null }
const owner = (id: number, kind: string, title: string, presentationKind: string, rest = {}) => ({ id, kind, title, presentationKind, enabled: true, ...rest })
beforeEach(() => { vi.clearAllMocks(); context.value = 'v1'; permitted.value = true; api.getApiDependents.mockResolvedValue({ owners: [], restricted: false }) })
it('only offers the content owner when associating an API from its reverse lookup', async () => {
  menus.menuTreeAll.mockResolvedValue([
    { id: 1, type: 1, title: '原页面' },
    { id: 2, type: 1, presentation: 'TAB', contentPage: {}, title: '引用页签' },
  ])
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } })
  await flushPromises()
  const state = (wrapper.vm.$ as any).setupState
  await state.loadCandidates()
  expect(state.candidates.map((item: {id: number}) => item.id)).toEqual([1])
  wrapper.unmount()
})
it('shows explicit page, tab and button dependents with independent carrier namespaces', async () => {
  api.getApiDependents.mockResolvedValue({ owners: [owner(7, 'MENU', '用户治理', 'PAGE'), owner(7, 'UI_ACTION', '平台用户', 'TAB', { parentMenuId: 7, pageTitle: '用户治理' }), owner(8, 'UI_ACTION', '查看平台用户', 'UI_ACTION', { parentMenuId: 7, parentUiActionId: 7, pageTitle: '用户治理', tabTitle: '平台用户' })], restricted: false })
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } }); await flushPromises()
  expect(api.getApiDependents).toHaveBeenCalledWith(5)
  expect(wrapper.text()).toContain('GET'); expect(wrapper.text()).toContain('/platform/users/{id}')
  expect(wrapper.text()).toContain('用户治理');(wrapper.vm.$ as any).setupState.section='UI_ACTION';await nextTick();expect(wrapper.text()).toContain('平台用户'); expect(wrapper.text()).toContain('查看平台用户')
  expect(wrapper.findAll('span').map(row => row.text())).toContain('页签'); wrapper.unmount()
})
it('does not label an unreadable relation as absent or infer names from paths', async () => {
  api.getApiDependents.mockResolvedValue({ owners: [owner(8, 'UI_ACTION', '按钮', 'UI_ACTION', { parentMenuId: 9, parentUiActionId: 10, pageTitle: null, tabTitle: null })], restricted: true })
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } }); await flushPromises()
  ;(wrapper.vm.$ as any).setupState.section='UI_ACTION';await nextTick();expect(wrapper.text()).toContain('部分关联读取受限'); expect(wrapper.text()).toContain('未读取或不可见')
  expect(wrapper.text()).not.toContain('当前权限下未读取到关联'); wrapper.unmount()
})
it('distinguishes restricted empty results and successful unassociated API', async () => {
  api.getApiDependents.mockResolvedValueOnce({ owners: [], restricted: true }).mockResolvedValueOnce({ owners: [], restricted: false })
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('当前无可读取的关联资源')
  await wrapper.findAll('button').find(button=>button.text()==='重新加载')!.trigger('click'); await flushPromises()
  expect(wrapper.text()).toContain('当前权限下未读取到关联'); wrapper.unmount()
})
it('discards a late response after authorization changes', async () => {
  let finish!: (value: unknown) => void
  api.getApiDependents.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } })
  permitted.value = false; context.value = 'v2'; await nextTick()
  finish({ owners: [owner(1, 'MENU', 'stale-secret', 'PAGE')], restricted: false }); await flushPromises()
  expect(wrapper.text()).not.toContain('stale-secret'); expect(wrapper.text()).toContain('当前无权读取'); wrapper.unmount()
})
it('offers retry after a failure without claiming no association', async () => {
  api.getApiDependents.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ owners: [], restricted: false })
  const wrapper = mount(ApiDependents, { props: { endpoint }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('关联资源读取失败'); expect(wrapper.text()).not.toContain('当前权限下未读取到关联')
  await wrapper.findAll('button').find(button=>button.text()==='重新加载')!.trigger('click'); await flushPromises(); expect(wrapper.text()).toContain('当前权限下未读取到关联'); wrapper.unmount()
})

it('keeps API business configuration separate from reverse association maintenance',async()=>{
 const wrapper=mount(ApiDependents,{props:{endpoint},global:{stubs}});await flushPromises()
 const state=(wrapper.vm.$ as any).setupState;state.changeSection('business');await nextTick()
 const editor=wrapper.findComponent({name:'ResourceBusinessPermissions'});expect(editor.props()).toMatchObject({kind:'API_ENDPOINT',resourceId:5,endpoint})
 expect(state.canMaintain).toBe(false);expect(wrapper.find('[data-business]').exists()).toBe(true);wrapper.unmount()
})
