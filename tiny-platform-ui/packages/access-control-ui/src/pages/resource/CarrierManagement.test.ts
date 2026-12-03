import { resourcePresentationKey } from '../../composables/resourcePresentation'
import { mount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ listCarriers: vi.fn(), listCarrierPage: vi.fn(), getCarrierForEdit: vi.fn(), createCarrier: vi.fn(), editCarrier: vi.fn(), deleteCarrier: vi.fn(), confirm: vi.fn(), menuTreeAll: vi.fn(), leave: vi.fn() }))
const identityScopeKey = ref('actor:platform'), context = ref('v1'), permitted = ref(true), menuPermitted = ref(true), viewPermitted = ref(true), writePermitted = ref(true), deletePermitted = ref(true)
vi.mock('../../api/menu', () => ({ menuTreeAll: api.menuTreeAll }))
vi.mock('../../composables/useMenuAuthorization', () => ({ useMenuAuthorization: () => ({ context, identityScopeKey,
  allows: () => menuPermitted.value,
  capture: () => { const original = context.value; return () => menuPermitted.value && original === context.value },
}) }))
vi.mock('../../api/carrier', () => api)
vi.mock('../../composables/operationVerificationDrafts', () => ({ confirmVerificationDraftLeave: api.leave }))
vi.mock('../../composables/operationVerificationDraftLeave', () => ({ confirmVerificationDraftLeaveInApp: api.leave }))
vi.mock('../../composables/useCarrierAuthorization', () => ({ useCarrierAuthorization: () => ({ context, identityScopeKey,
  allows: (_kind: string, verb: string) => permitted.value && (verb !== 'delete' || deletePermitted.value) && (verb !== 'requirements:view' || writePermitted.value) && (verb !== 'view' || viewPermitted.value) && (!['edit', 'create', 'requirements:change'].includes(verb) || writePermitted.value),
  capture: (_kind: string, verb: string) => { const original = context.value; return () => permitted.value && (!['edit', 'create', 'requirements:change'].includes(verb) || writePermitted.value) && original === context.value },
}) }))
vi.mock('ant-design-vue', () => ({ Modal: { confirm: api.confirm }, message: { success: vi.fn() } }))
import Page from './CarrierManagement.vue'
async function openMore(wrapper: any, index = 0) {
  const dropdown = wrapper.findAll('[data-dropdown]')[index]
  if (dropdown && !dropdown.find('[role="menu"]').exists()) await dropdown.find('button[aria-label="更多操作"]').trigger('click')
}
const actionLabel=(button:any)=>button.attributes('aria-label') || button.text()
async function clickAction(wrapper: any, name: string, index = 0) {
  if(name==='搜索')name='查询'
  if (name === '资源详情') return wrapper.findAll('button[aria-label="查看"]')[index].trigger('click')
  let button = wrapper.findAll('button').filter((b: any) => actionLabel(b) === name)[index]
  if (!button) { await openMore(wrapper, index); button = wrapper.findAll('[data-dropdown]')[index].findAll('button').find((b: any) => actionLabel(b) === name) }
  await button!.trigger('click')
}
const stubs = {
  UiActionRelations:{name:'UiActionRelations',props:['ownerId','resource'],template:'<div/>'},
  UiActionFunctionReferences: { name:'UiActionFunctionReferences', props:['ownerId'], template:'<div />' },
  'a-collapse': { template: '<div><slot /></div>' },
  'a-collapse-panel': { props:['header'], template:'<section :aria-label="header"><slot /></section>' },
  'a-tooltip': { template: '<span><slot /></span>' },
  'a-dropdown': { data: () => ({ open: false }), template: '<div data-dropdown><span @click="open = !open"><slot /></span><div v-if="open" role="menu" @click="open = false"><slot name="overlay" /></div></div>' },
  'a-menu': { template: '<div><slot /></div>' },
  'a-menu-item': { emits: ['click'], template: '<button role="menuitem" @click="$emit(\'click\')"><slot /></button>' },
  'a-menu-divider': true,
  'a-form': { template: '<form><slot /></form>' }, 'a-form-item': { template: '<div><slot /></div>' },
  'a-card': { template: '<div><slot /></div>' }, 'a-tabs': { template: '<div><slot /></div>' }, 'a-tab-pane': true,
  'a-space': { template: '<div><slot /></div>' }, 'a-input': true, 'a-button': { emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>' },
  'a-alert': { props: ['message'], template: '<div>{{ message }}</div>' },
  'a-table': { name: 'CarrierTable', inheritAttrs: false, props: ['dataSource', 'columns'], template: '<div v-for="row in dataSource" :key="row.id">{{ row.name }}<span v-for="col in columns" :key="col.key || col.dataIndex"><slot name="bodyCell" :column="col" :record="row" /></span></div>' },
  'a-drawer': true, ResourceForm: true, CarrierRequirementsEditor: true,
}
beforeEach(() => { vi.clearAllMocks(); api.listCarrierPage.mockImplementation((kind, query) => api.listCarriers(kind, query).then((content: unknown[]) => ({ content, totalElements: content.length }))); api.leave.mockReturnValue(true); context.value = 'v1'; identityScopeKey.value = 'actor:platform'; permitted.value = true; menuPermitted.value = true; viewPermitted.value = true; writePermitted.value = true; deletePermitted.value = true; api.menuTreeAll.mockResolvedValue([]); api.getCarrierForEdit.mockResolvedValue(undefined); api.listCarriers.mockResolvedValue([{ id: 7, kind: 'UI_ACTION', name: 'visible' }]) })
it('opens dependency maintenance with numeric identity from the JSON string ID', async () => {
  api.listCarriers.mockResolvedValue([{ id: '5722', kind: 'UI_ACTION', name: 'visible' }])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: { ...stubs,
    'a-drawer': { props: ['open'], template: '<div v-if="open"><slot /></div>' },
    ApiDependencyEditor: { name: 'ApiDependencyEditor', props: ['owner', 'ownerId'], template: '<div />' },
  } } })
  await flushPromises()
  await clickAction(wrapper, '资源关联')
  expect(wrapper.findComponent({ name: 'UiActionRelations' }).props('ownerId')).toBe(5722)
  wrapper.unmount()
})
it('uses an explicit namespace and bounded query', async () => {
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(api.listCarrierPage).toHaveBeenCalledWith('UI_ACTION', { identifier: undefined, enabled: undefined, limit: 20, offset: 0 })
  expect(wrapper.text()).toContain('visible'); wrapper.unmount()
})
it('discards a late list after permission context changes', async () => {
  let resolve!: (rows: unknown) => void
  api.listCarriers.mockReturnValueOnce(new Promise(done => { resolve = done }))
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } })
  permitted.value = false; context.value = 'v2'; await nextTick()
  resolve([{ id: 7, kind: 'UI_ACTION', name: 'stale-secret' }]); await flushPromises()
  expect(wrapper.text()).not.toContain('stale-secret'); wrapper.unmount()
})
it('does not submit a saved deletion confirmation after context drift', async () => {
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  await clickAction(wrapper, '删除')
  expect(api.confirm).toHaveBeenCalledOnce()
  const confirmation = api.confirm.mock.calls[0]![0]
  context.value = 'v2'; await nextTick(); await confirmation.onOk()
  expect(api.deleteCarrier).not.toHaveBeenCalled(); wrapper.unmount()
})
it('rejects a saved deletion confirmation after leaving the tab', async () => {
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  await clickAction(wrapper, '删除')
  const confirmation = api.confirm.mock.calls[0]![0]
  wrapper.unmount()
  await confirmation.onOk()
  expect(api.deleteCarrier).not.toHaveBeenCalled()
})
it('resolves the owning page and an off-page tab by explicit IDs, not a matching path', async () => {
  api.listCarriers.mockResolvedValue([{ id: '9', kind: 'UI_ACTION', name: '新增平台用户', parentMenuId: '295', parentUiActionId: '5752', pagePath: '/wrong-path' }])
  api.menuTreeAll.mockResolvedValue([{ id: 100, title: '错误同路径页面', url: '/wrong-path' }, { id: '295', type: 1, title: '用户治理', children: [] }])
  viewPermitted.value = false
  api.listCarriers.mockResolvedValueOnce([{ id: '9', kind: 'UI_ACTION', name: '新增平台用户', parentMenuId: '295', parentUiActionId: '5752', pagePath: '/wrong-path' }]).mockResolvedValue([{ id: 5752, kind: 'UI_ACTION', title: '平台用户', presentationKind: 'TAB', parentMenuId: 295 }])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(api.listCarriers).toHaveBeenCalledWith('UI_ACTION', { parentMenuId: 295, limit: 100, offset: 0 })
  expect(api.getCarrierForEdit).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('用户治理'); expect(wrapper.text()).toContain('平台用户')
  expect(wrapper.text()).not.toContain('错误同路径页面'); wrapper.unmount()
})
it('shows an explicit missing page association and no tab for a direct child', async () => {
  api.listCarriers.mockResolvedValue([{ id: 9, kind: 'UI_ACTION', name: '未绑定操作', parentMenuId: null, parentUiActionId: null }])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('未绑定页面'); expect(api.getCarrierForEdit).not.toHaveBeenCalled(); wrapper.unmount()
})
it('distinguishes an unreadable page and an explicitly forbidden tab detail', async () => {
  menuPermitted.value = false
  api.listCarriers.mockResolvedValue([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }])
  api.listCarriers.mockResolvedValueOnce([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }]).mockRejectedValue({ response: { status: 403 } })
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(api.menuTreeAll).not.toHaveBeenCalled(); expect(wrapper.text()).toContain('无权读取'); wrapper.unmount()
})
it('does not mislabel an invisible page as a deleted association', async () => {
  api.listCarriers.mockResolvedValue([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }])
  api.listCarriers.mockResolvedValueOnce([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }]).mockResolvedValue([])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('未找到或不可见'); expect(wrapper.text()).toContain('未找到或不可见'); wrapper.unmount()
})
it('rejects a parent tab belonging to a different page', async () => {
  api.listCarriers.mockResolvedValue([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }])
  api.listCarriers.mockResolvedValueOnce([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }]).mockResolvedValue([{ id: 5752, kind: 'UI_ACTION', title: '其他页签', presentationKind: 'TAB', parentMenuId: 999 }])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('页面关联不一致'); expect(wrapper.text()).not.toContain('其他页签'); wrapper.unmount()
})
it('discards late page and parent names after authorization context changes', async () => {
  let pageDone!: (rows: unknown) => void, tabDone!: (row: unknown) => void
  api.listCarriers.mockResolvedValue([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }])
  api.menuTreeAll.mockReturnValueOnce(new Promise(done => { pageDone = done }))
  api.listCarriers.mockResolvedValueOnce([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }]).mockReturnValueOnce(new Promise(done => { tabDone = done }))
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  permitted.value = false; menuPermitted.value = false; context.value = 'v2'; await nextTick()
  pageDone([{ id: 295, title: 'stale-page-secret' }]); tabDone([{ id: 5752, kind: 'UI_ACTION', title: 'stale-tab-secret', presentationKind: 'TAB', parentMenuId: 295 }]); await flushPromises()
  expect(wrapper.text()).not.toContain('stale-page-secret'); expect(wrapper.text()).not.toContain('stale-tab-secret'); wrapper.unmount()
})
it('continues the bounded owner-page list until the parent tab is found', async () => {
  api.listCarriers.mockResolvedValueOnce([{ id: 9, kind: 'UI_ACTION', name: '按钮', parentMenuId: 295, parentUiActionId: 5752 }])
    .mockResolvedValueOnce(Array.from({ length: 100 }, (_, index) => ({ id: index + 10000, kind: 'UI_ACTION', parentMenuId: 295 })))
    .mockResolvedValueOnce([{ id: 5752, kind: 'UI_ACTION', title: '第二页父页签', parentMenuId: 295, presentationKind: 'TAB' }])
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } }); await flushPromises()
  expect(api.listCarriers).toHaveBeenCalledWith('UI_ACTION', { parentMenuId: 295, limit: 100, offset: 100 })
  expect(wrapper.text()).toContain('第二页父页签'); wrapper.unmount()
})
it('keeps reverse relations on ordinary refresh but clears them when read is lost', async () => {
  api.listCarriers.mockResolvedValue([{ id: '42', kind: 'API_ENDPOINT', name: 'detail', method: 'GET', uri: '/users/{id}' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: { ...stubs,
    'a-drawer': { props: ['open'], template: '<div v-if="open"><slot /></div>' },
    ApiDependents: { name: 'ApiDependents', props: ['endpoint'], template: '<div />' },
  } } })
  await flushPromises()
  await clickAction(wrapper, '关联资源')
  expect(wrapper.findComponent({ name: 'ApiDependents' }).props('endpoint').id).toBe('42')
  context.value = 'v2'; await nextTick()
  expect(wrapper.findComponent({ name: 'ApiDependents' }).exists()).toBe(true)
  permitted.value = false; await nextTick()
  expect(wrapper.findComponent({ name: 'ApiDependents' }).exists()).toBe(false); wrapper.unmount()
})
const draftStubs = { ...stubs,
  'a-drawer': { props: ['open'], template: '<aside v-if="open"><slot /></aside>' },
  ResourceForm: { name: 'ResourceForm', props: ['value', 'readReady'], emits: ['save'], template: '<div data-draft>{{ value?.title }}<button @click="$emit(\'save\', {})">提交草稿</button></div>' },
}
it.each(['UI_ACTION','API_ENDPOINT'] as const)('opens and saves %s with editing permission and no independent viewing grant',async kind=>{
  viewPermitted.value=false
  const row={id:7,kind,title:'editable within scope'}
  api.listCarriers.mockResolvedValue([row]);api.getCarrierForEdit.mockResolvedValue(row)
  const wrapper=mount(Page,{props:{kind},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper,'编辑');await flushPromises()
  expect(api.getCarrierForEdit).toHaveBeenCalledWith(kind,7)
  expect(wrapper.findComponent({name:'ResourceForm'}).props('readReady')).toBe(true)
  await wrapper.find('[data-draft] button').trigger('click');await flushPromises()
  expect(api.editCarrier).toHaveBeenCalledWith(kind,7,{})
  wrapper.unmount()
})
it('keeps the original draft after current PBAC re-read without replacing its value', async () => {
  api.getCarrierForEdit.mockResolvedValue({ id: 7, kind: 'UI_ACTION', title: 'original', functionReference: true,
    referenceTarget: { id: 9, name: 'submit', title: '原可见目标' } })
  const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper, '编辑');await flushPromises()
  const original=wrapper.findComponent({name:'ResourceForm'}).props('value')
  api.getCarrierForEdit.mockResolvedValue({ id: 7, kind: 'UI_ACTION', title: 'server changed', functionReference: true, referenceTarget: null })
  context.value='v2';await nextTick();await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).props('value')).toBe(original)
  expect(original).toMatchObject({ title: 'original', functionReference: true, referenceTarget: null })
  expect(wrapper.findComponent({name:'ResourceForm'}).props('readReady')).toBe(true)
  identityScopeKey.value='other';await nextTick();expect(wrapper.find('[data-draft]').exists()).toBe(false);wrapper.unmount()
})
it('retains but blocks a draft on network failure and clears it on current object 403', async () => {
  api.getCarrierForEdit.mockResolvedValue({ id:7,kind:'UI_ACTION',title:'draft' })
  const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper, '编辑');await flushPromises()
  api.getCarrierForEdit.mockRejectedValue(Error('offline'));context.value='v2';await nextTick();await flushPromises()
  expect(wrapper.find('[data-draft]').exists()).toBe(true);expect(wrapper.findComponent({name:'ResourceForm'}).props('readReady')).toBe(false)
  await clickAction(wrapper, '提交草稿');expect(api.editCarrier).not.toHaveBeenCalled()
  api.getCarrierForEdit.mockRejectedValue({response:{status:403}});context.value='v3';await nextTick();await flushPromises()
  expect(wrapper.find('[data-draft]').exists()).toBe(false);wrapper.unmount()
})

it('keeps a new draft through refresh but denies submission immediately after write removal', async()=>{
  const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper, '新增');await flushPromises()
  expect(wrapper.find('[data-draft]').exists()).toBe(true)
  writePermitted.value=false;context.value='v2';await nextTick();await flushPromises()
  expect(wrapper.find('[data-draft]').exists()).toBe(true)
  await clickAction(wrapper, '提交草稿')
  expect(api.createCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it('hides a withdrawn managed button while retaining independent association and sibling actions', async () => {
  const visible = ref(new Set(['ui-action-create','ui-action-edit','ui-action-delete','ui-action-requirements-read','ui-action-api-dependencies-read']))
  const wrapper = mount(Page,{props:{kind:'UI_ACTION'},global:{stubs,provide:{[resourcePresentationKey as symbol]:(key:string)=>visible.value.has(key)}}})
  await flushPromises();expect(wrapper.find('[aria-label="编辑"]').exists()).toBe(true)
  visible.value = new Set(['ui-action-create','ui-action-api-dependencies-read']);await nextTick();await flushPromises()
  expect(wrapper.find('[aria-label="编辑"]').exists()).toBe(false);expect(wrapper.text()).not.toContain('访问要求')
  expect(wrapper.find('[aria-label="新增"]').exists()).toBe(true);await openMore(wrapper);expect(wrapper.text()).toContain('资源关联')
  expect(api.editCarrier).not.toHaveBeenCalled();expect(api.deleteCarrier).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('retains query conditions for structured verification and requires another explicit query', async () => {
  api.listCarriers.mockRejectedValue({ response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:api-endpoint:list' } } })
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: { ...stubs, 'a-input': { props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />' } } } })
  await flushPromises(); await wrapper.find('input').setValue('kept-filter')
  await clickAction(wrapper, '搜索'); await flushPromises()
  expect(wrapper.text()).toContain('查询条件已保留，请完成二次验证后再次点击搜索')
  expect((wrapper.find('input').element as HTMLInputElement).value).toBe('kept-filter')
  const count = api.listCarriers.mock.calls.length
  window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed')); await flushPromises()
  expect(api.listCarriers).toHaveBeenCalledTimes(count)
  api.listCarriers.mockResolvedValue([])
  await clickAction(wrapper, '搜索'); await flushPromises()
  expect(api.listCarriers).toHaveBeenLastCalledWith('API_ENDPOINT', expect.objectContaining({ name: 'kept-filter' })); wrapper.unmount()
})
it('keeps the ordinary query failure for rate limits', async () => {
  api.listCarriers.mockRejectedValue({ response: { status: 429, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:api-endpoint:list' } } })
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs } }); await flushPromises()
  expect(wrapper.text()).toContain('查询失败，请重试。'); expect(wrapper.text()).not.toContain('查询条件已保留'); wrapper.unmount()
})

const detailStubs = { ...stubs,
  'a-drawer': { props: ['open', 'title'], emits: ['close'], template: '<aside v-if="open" :aria-label="title"><button data-drawer-close @click="$emit(\'close\')">关闭抽屉</button><slot name="extra"/><slot /><footer><slot name="footer" /></footer></aside>' },
  HttpResourceAttributesPanel: { name: 'HttpResourceAttributesPanel', props: ['endpoint', 'attributes'], template: '<section data-resource-detail>{{ endpoint.name }} {{ attributes?.bindingId }}</section>' },
}
it('opens API resource details from list-read without view permission or an expansion row', async () => {
  viewPermitted.value = false; writePermitted.value = false
  api.listCarriers.mockResolvedValue([{ id: '42', kind: 'API_ENDPOINT', name: 'list-metadata', method: 'GET', uri: '/users', httpResource: { bindingId: 'deployed-binding' } }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: detailStubs, provide: { [resourcePresentationKey as symbol]: () => false } } })
  await flushPromises()
  const table = wrapper.findComponent({ name: 'CarrierTable' })
  expect(table.exists()).toBe(true)
  expect(table.vm.$slots.expandedRowRender).toBeUndefined()
  expect(wrapper.find('[data-resource-detail]').exists()).toBe(false)
  await clickAction(wrapper, '资源详情')
  const panel = wrapper.findComponent({ name: 'ResourceForm' })
  expect(panel.props('value').id).toBe('42')
  expect(panel.props('value').httpResource.bindingId).toBe('deployed-binding')
  expect(panel.props('readonly')).toBe(true)
  expect(wrapper.find('button[aria-label="切换到编辑"]').exists()).toBe(false)
  expect(api.getCarrierForEdit).not.toHaveBeenCalled(); expect(api.editCarrier).not.toHaveBeenCalled()
  wrapper.unmount()
})
it('does not show API resource details in the tab and button namespace', async () => {
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: detailStubs } })
  await flushPromises(); expect(wrapper.find('button[aria-label="查看"]').exists()).toBe(true);await clickAction(wrapper,'资源详情');expect(wrapper.find('[data-resource-detail]').exists()).toBe(false);expect((wrapper.vm.$ as any).setupState.current.kind).toBe('UI_ACTION')
  wrapper.unmount()
})
it('opens function references in UI action details with list alone', async () => {
  viewPermitted.value = false; writePermitted.value = false
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: detailStubs } })
  await flushPromises()
  expect(wrapper.findComponent({ name: 'UiActionFunctionReferences' }).exists()).toBe(false)
  await clickAction(wrapper, '资源详情')
  expect(wrapper.find('section[aria-label="功能引用"]').exists()).toBe(true)
  expect(wrapper.getComponent({ name: 'UiActionFunctionReferences' }).props('ownerId')).toBe(7)
  await wrapper.setProps({ kind: 'API_ENDPOINT' })
  expect(wrapper.findComponent({ name: 'UiActionFunctionReferences' }).exists()).toBe(false)
  wrapper.unmount()
})
it('closes readonly details without invoking the verification draft guard', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'first' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: detailStubs } })
  await flushPromises()
  await clickAction(wrapper, '资源详情')
  api.leave.mockReturnValue(false)
  await wrapper.find('[data-drawer-close]').trigger('click')
  expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false)
  expect(api.leave).not.toHaveBeenCalled(); wrapper.unmount()
})
it('clears detail snapshots on authorization recheck, identity change or read loss', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'current-detail' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: detailStubs } })
  await flushPromises(); await clickAction(wrapper, '资源详情')
  api.leave.mockReturnValue(false); context.value = 'v2'; await nextTick(); await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false)
  identityScopeKey.value = 'other-actor'; await nextTick(); await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false)
  await clickAction(wrapper, '资源详情')
  permitted.value = false; await nextTick(); await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false)
  expect(api.leave).not.toHaveBeenCalled()
  wrapper.unmount()
})

const verificationStubs = { ...detailStubs,
  HttpOperationVerificationPanel: { name: 'HttpOperationVerificationPanel', props: ['endpoint'], template: '<section data-verification-config>{{ endpoint.name }}</section>' },
}
it('opens independent verification configuration with its own existing display grant and clears when withdrawn', async () => {
  viewPermitted.value = false
  const visible = ref(new Set(['api-endpoint-operation-verification-change']))
  api.listCarriers.mockResolvedValue([{ id: '42', kind: 'API_ENDPOINT', name: 'configure-this' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: verificationStubs, provide: { [resourcePresentationKey as symbol]: (key: string) => visible.value.has(key) } } })
  await flushPromises()
  expect(wrapper.text()).not.toContain('访问要求')
  await clickAction(wrapper, '二次验证配置')
  expect(wrapper.findComponent({ name: 'HttpOperationVerificationPanel' }).props('endpoint').id).toBe('42')
  expect(wrapper.find('[data-resource-detail]').exists()).toBe(false)
  expect(api.getCarrierForEdit).not.toHaveBeenCalled()
  api.leave.mockReturnValue(false); context.value = 'v2'; await nextTick(); await flushPromises()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(true)
  visible.value = new Set(); await nextTick()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  expect(api.leave).not.toHaveBeenCalled(); wrapper.unmount()
})
it('hides configuration after write removal while keeping readonly details', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'allowed' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: verificationStubs } })
  await flushPromises(); await openMore(wrapper); expect(wrapper.text()).toContain('二次验证配置')
  await clickAction(wrapper, '二次验证配置')
  writePermitted.value = false; await nextTick()
  expect(wrapper.text()).not.toContain('二次验证配置'); expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  expect(wrapper.find('button[aria-label="查看"]').exists()).toBe(true); wrapper.unmount()
})
it('guards dirty configuration close and replacement, clears on identity and list loss', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'first' }, { id: 43, kind: 'API_ENDPOINT', name: 'second' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: verificationStubs } })
  await flushPromises()
  await clickAction(wrapper, '二次验证配置', 0); api.leave.mockReturnValue(false)
  await wrapper.find('[data-drawer-close]').trigger('click')
  expect(wrapper.find('[data-verification-config]').exists()).toBe(true)
  await clickAction(wrapper, '二次验证配置', 1)
  expect(wrapper.findComponent({ name: 'HttpOperationVerificationPanel' }).props('endpoint').id).toBe(42)
  api.leave.mockReturnValue(true); await clickAction(wrapper, '二次验证配置', 1)
  expect(wrapper.findComponent({ name: 'HttpOperationVerificationPanel' }).props('endpoint').id).toBe(43)
  await wrapper.find('[data-drawer-close]').trigger('click')
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  await clickAction(wrapper, '二次验证配置', 0); identityScopeKey.value = 'other'; await nextTick(); await flushPromises()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  await clickAction(wrapper, '二次验证配置')
  permitted.value = false; await nextTick()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false); wrapper.unmount()
})

it('never reopens configuration from a pending leave confirmation after revoke and regrant', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'first' }, { id: 43, kind: 'API_ENDPOINT', name: 'second' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: verificationStubs } })
  await flushPromises()
  await clickAction(wrapper, '二次验证配置', 0)
  let resolve!: (value: boolean) => void
  api.leave.mockReturnValueOnce(new Promise<boolean>(done => { resolve = done }))
  await clickAction(wrapper, '二次验证配置', 1)
  writePermitted.value = false; await nextTick()
  writePermitted.value = true; await nextTick()
  resolve(true); await flushPromises()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  wrapper.unmount()
})
it('does not let a pending close affect a later identity configuration', async () => {
  api.listCarriers.mockResolvedValue([{ id: 42, kind: 'API_ENDPOINT', name: 'first' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: verificationStubs } })
  await flushPromises(); await clickAction(wrapper, '二次验证配置')
  let resolve!: (value: boolean) => void
  api.leave.mockReturnValueOnce(new Promise<boolean>(done => { resolve = done }))
  await wrapper.find('[data-drawer-close]').trigger('click')
  identityScopeKey.value = 'new-identity'; await nextTick(); await flushPromises()
  resolve(true); await flushPromises()
  expect(wrapper.find('[data-verification-config]').exists()).toBe(false)
  await clickAction(wrapper, '二次验证配置')
  expect(wrapper.find('[data-verification-config]').exists()).toBe(true); wrapper.unmount()
})

it('does not render bottom close footer in resource or verification drawers', async () => {
  api.listCarriers.mockResolvedValue([{ id: 7, kind: 'API_ENDPOINT', name: 'api' }])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs: { ...stubs, 'a-drawer': { template: '<section><slot/><footer><slot name="footer"/></footer></section>' } } } }); await flushPromises()
  expect(wrapper.findAll('footer').every(footer => footer.text() === '')).toBe(true)
  wrapper.unmount()
})

it('preserves the exact editing draft on identity conflict and requires manual resubmission', async()=>{
  api.getCarrierForEdit.mockResolvedValue({id:7,kind:'UI_ACTION',title:'draft'})
  api.editCarrier.mockRejectedValueOnce({response:{status:409,data:{detail:'当前作用域内资源标识已存在'}}})
  const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper, '编辑');await flushPromises()
  const draft=wrapper.findComponent({name:'ResourceForm'}).props('value')
  await clickAction(wrapper, '提交草稿');await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).props('value')).toBe(draft)
  expect(wrapper.text()).toContain('资源标识已存在；当前草稿已保留')
  expect(api.editCarrier).toHaveBeenCalledTimes(1)
  wrapper.unmount()
})

it('uses authorized totals, changes pages and resets to the first page after resizing', async () => {
  api.listCarrierPage.mockResolvedValue({content:[{id:7,kind:'API_ENDPOINT',name:'owned'}],totalElements:81})
  const wrapper=mount(Page,{props:{kind:'API_ENDPOINT'},global:{stubs:{...stubs,
    'a-pagination':{name:'ResourcePagination',props:['current','pageSize','total'],emits:['change'],template:`<div>共 {{total}} 条，第 {{current}} 页<button @click="$emit('change',2,pageSize)">下一页资源</button><button @click="$emit('change',current,50)">每页50条</button></div>`},
  }}})
  await flushPromises()
  expect(wrapper.text()).toContain('共 81 条，第 1 页')
  await wrapper.findAll('button').find(b=>b.text()==='下一页资源')!.trigger('click');await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('API_ENDPOINT',{name:undefined,enabled:undefined,limit:20,offset:20})
  expect(wrapper.text()).toContain('第 2 页')
  await wrapper.findAll('button').find(b=>b.text()==='每页50条')!.trigger('click');await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('API_ENDPOINT',{name:undefined,enabled:undefined,limit:50,offset:0})
  expect(wrapper.text()).toContain('第 1 页')
  wrapper.unmount()
})

const filterStubs = {
  ...stubs,
  'a-form-item': { props: ['label'], template: '<label>{{ label }}<slot /></label>' },
  'a-input': { props: ['value'], emits: ['update:value'], template: `<input :value="value" @input="$emit('update:value',$event.target.value)" />` },
  'a-select': { props: ['value', 'options'], emits: ['update:value'], template: `<select :value="value === undefined ? '' : String(value)" @change="$emit('update:value',$event.target.value === '' ? undefined : $event.target.value)"><option value="">全部状态</option><option value="true">启用</option><option value="false">停用</option></select>` },
  'a-pagination': { name: 'ResourcePagination', props: ['current', 'pageSize', 'total'], emits: ['change'], template: '<div />' },
}

it('displays the reference classification on initial load, pagination and identifier search', async () => {
  const source = { id: 7, kind: 'UI_ACTION', title: '申请角色授权', functionReference: true,
    referenceTarget: { id: 9, name: 'submit-approval', title: '发起申请', pageTitle: '平台角色赋权审批' } }
  const target = { id: 9, kind: 'UI_ACTION', title: '发起角色赋权申请', functionReference: false }
  api.listCarrierPage
    .mockResolvedValueOnce({ content: [source, target], totalElements: 21 })
    .mockResolvedValueOnce({ content: [{ id: 10, kind: 'UI_ACTION', title: '未返回类型' }], totalElements: 21 })
    .mockResolvedValueOnce({ content: [source], totalElements: 1 })
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: {
    ...filterStubs,
    'a-pagination': { props: ['current', 'pageSize', 'total'], emits: ['change'], template: `<button v-if="current * pageSize < total" @click="$emit('change', current + 1, pageSize)">下一页</button>` },
  } } })
  await flushPromises()
  expect(wrapper.getComponent({ name: 'CarrierTable' }).props('columns')[1].title).toBe('入口类型')
  expect(wrapper.get('button[aria-label="引用入口，查看申请角色授权的功能引用"]').text()).toBe('引用入口')
  expect(wrapper.text()).toContain('平台角色赋权审批 › 发起申请')
  expect(wrapper.text()).toContain('直接入口')
  expect(api.listCarrierPage).toHaveBeenCalledTimes(1)
  await clickAction(wrapper, '下一页')
  await flushPromises()
  expect(wrapper.text()).toContain('未知')
  expect(wrapper.text()).not.toContain('直接入口')
  expect(wrapper.text()).not.toContain('平台角色赋权审批')
  expect(wrapper.find('button[aria-label^="引用入口"]').exists()).toBe(false)
  await wrapper.get('input').setValue('platform:role:approval:submit')
  await clickAction(wrapper, '查询')
  await flushPromises()
  expect(wrapper.get('button[aria-label^="引用入口"]').text()).toBe('引用入口')
  expect(api.listCarrierPage).toHaveBeenCalledTimes(3)
  expect(api.listCarriers).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('keeps a restricted target distinct from a direct entrance without loading additional targets', async () => {
  api.listCarrierPage.mockResolvedValue({ content: [
    { id: 7, kind: 'UI_ACTION', functionReference: true, referenceTarget: null },
    { id: 8, kind: 'UI_ACTION', functionReference: true, referenceTarget: { id: 9, name: 'submit', title: '发起申请' } },
  ], totalElements: 2 })
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs } })
  await flushPromises()
  expect(wrapper.findAll('.reference-target').map(node => node.text())).toEqual(['引用目标不可见', '发起申请'])
  expect(wrapper.text()).not.toContain('直接入口')
  expect(api.listCarrierPage).toHaveBeenCalledTimes(1)
  expect(api.getCarrierForEdit).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('opens the function references panel from the source row and keeps ordinary details collapsed', async () => {
  const { Collapse, CollapsePanel } = await vi.importActual<typeof import('ant-design-vue')>('ant-design-vue')
  api.listCarrierPage.mockResolvedValue({ content: [{ id: 7, kind: 'UI_ACTION', title: '申请角色授权', functionReference: true }], totalElements: 1 })
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: {
    stubs: { ...detailStubs, 'a-collapse': Collapse, 'a-collapse-panel': CollapsePanel },
  } })
  await flushPromises()
  await wrapper.get('button[aria-label^="引用入口"]').trigger('click')
  expect(wrapper.get('[role="button"][aria-expanded]').attributes('aria-expanded')).toBe('true')
  expect(wrapper.getComponent({ name: 'UiActionFunctionReferences' }).props('ownerId')).toBe(7)
  await wrapper.get('[data-drawer-close]').trigger('click')
  await clickAction(wrapper, '资源详情')
  expect(wrapper.get('[role="button"][aria-expanded]').attributes('aria-expanded')).toBe('false')
  expect(api.getCarrierForEdit).not.toHaveBeenCalled()
  wrapper.unmount()
})

it.each([
  { kind: 'UI_ACTION', label: '资源或业务权限标识', filter: 'identifier', input: '  access:role:list  ', value: 'access:role:list' },
  { kind: 'API_ENDPOINT', label: '资源标识', filter: 'name', input: 'owned-resource', value: 'owned-resource' },
] as const)('searches, paginates and resets the $kind filter through the visible form', async ({ kind, label, filter, input, value }) => {
  api.listCarrierPage.mockResolvedValue({ content: [], totalElements: 42 })
  const wrapper = mount(Page, { props: { kind }, global: { stubs: filterStubs } })
  await flushPromises()
  const field = wrapper.get('input')
  const pagination = wrapper.getComponent({ name: 'ResourcePagination' })
  expect(field.element.closest('label')?.textContent).toBe(label)
  pagination.vm.$emit('change', 2, 20)
  await flushPromises()
  await field.setValue(input)
  await wrapper.get('select').setValue('false')
  await clickAction(wrapper, '查询')
  await flushPromises()
  const query = { [filter]: value, enabled: false, limit: 20, offset: 0 }
  expect(api.listCarrierPage).toHaveBeenLastCalledWith(kind, query)
  pagination.vm.$emit('change', 2, 20)
  await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith(kind, { ...query, offset: 20 })
  await clickAction(wrapper, '重置')
  await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith(kind, { [filter]: undefined, enabled: undefined, limit: 20, offset: 0 })
  expect(field.element.value).toBe('')
  wrapper.unmount()
})

it('clears the UI action search when changing identity scope or resource kind', async () => {
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: filterStubs } })
  await flushPromises()
  await wrapper.get('input').setValue('access:role:list')
  await clickAction(wrapper, '查询')
  identityScopeKey.value = 'actor:tenant:2'
  context.value = 'v2'
  await flushPromises()
  expect(wrapper.get('input').element.value).toBe('')
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { identifier: undefined, enabled: undefined, limit: 20, offset: 0 })
  await wrapper.get('input').setValue('action-resource')
  await wrapper.setProps({ kind: 'API_ENDPOINT' })
  await flushPromises()
  expect(wrapper.get('input').element.value).toBe('')
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('API_ENDPOINT', { name: undefined, enabled: undefined, limit: 20, offset: 0 })
  wrapper.unmount()
})

it('offers resource identifier search when business permission bindings are unreadable', async () => {
  writePermitted.value = false
  const wrapper = mount(Page, { props: { kind: 'UI_ACTION' }, global: { stubs: filterStubs } })
  await flushPromises()
  expect(wrapper.get('input').element.closest('label')?.textContent).toBe('资源标识')
  await wrapper.get('input').setValue('  action-resource  ')
  await clickAction(wrapper, '查询')
  await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { name: 'action-resource', enabled: undefined, limit: 20, offset: 0 })
  writePermitted.value = true
  context.value = 'v2'
  await flushPromises()
  expect(wrapper.get('input').element.closest('label')?.textContent).toBe('资源或业务权限标识')
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { identifier: 'action-resource', enabled: undefined, limit: 20, offset: 0 })
  writePermitted.value = false
  context.value = 'v3'
  await flushPromises()
  expect(wrapper.get('input').element.closest('label')?.textContent).toBe('资源标识')
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { name: 'action-resource', enabled: undefined, limit: 20, offset: 0 })
  wrapper.unmount()
})

it('keeps view as an accessible icon and hides secondary actions until More is opened', async () => {
 api.listCarriers.mockResolvedValue([{id:42,kind:'API_ENDPOINT',name:'api'}])
 const wrapper=mount(Page,{props:{kind:'API_ENDPOINT'},global:{stubs}});await flushPromises()
 expect(wrapper.find('button[aria-label="查看"]').exists()).toBe(true)
 expect(wrapper.find('[role="menu"]').exists()).toBe(false)
 expect(wrapper.text()).not.toContain('二次验证配置')
 await openMore(wrapper)
 expect(wrapper.find('[role="menu"]').text()).toContain('二次验证配置')
 expect(wrapper.find('button[aria-label="删除"]').exists()).toBe(true);expect(wrapper.find('[role="menu"] [aria-label="删除"]').exists()).toBe(false)
 await clickAction(wrapper,'删除')
 expect(api.confirm).toHaveBeenCalledOnce();expect(api.deleteCarrier).not.toHaveBeenCalled()
 wrapper.unmount()
})
it('hides More when no secondary action is authorized while retaining read-only view', async () => {
 viewPermitted.value=false;writePermitted.value=false;deletePermitted.value=false
 api.listCarriers.mockResolvedValue([{id:42,kind:'API_ENDPOINT',name:'api'}])
 const noSecondary={...stubs}
 const wrapper=mount(Page,{props:{kind:'API_ENDPOINT'},global:{stubs:noSecondary,provide:{[resourcePresentationKey as symbol]:()=>false}}});await flushPromises()
 expect(wrapper.find('button[aria-label="更多操作"]').exists()).toBe(false)
 expect(wrapper.find('button[aria-label="查看"]').exists()).toBe(true)
 wrapper.unmount()
})

it.each(['UI_ACTION', 'API_ENDPOINT'] as const)('keeps %s creation discoverable but disabled without write permission', async kind => {
  writePermitted.value = false
  const wrapper = mount(Page, { props: { kind }, global: { stubs } })
  await flushPromises()
  const create = wrapper.findAll('button').find(button => actionLabel(button) === '新增')!
  expect(create.exists()).toBe(true)
  expect(create.attributes('disabled')).toBeDefined()
  await create.trigger('click')
  expect(api.createCarrier).not.toHaveBeenCalled()
  expect(wrapper.findComponent({ name: 'ResourceForm' }).exists()).toBe(false)
  wrapper.unmount()
})

it.each([
  { display: false, view: true, expected: false },
  { display: true, view: false, expected: true },
  { display: true, view: true, expected: true },
])('uses API editing permission without requiring independent viewing permission: %j', async ({ display, view, expected }) => {
  api.listCarriers.mockResolvedValue([{ id: 7, kind: 'API_ENDPOINT', name: 'fixture', title: 'Fixture', method: 'GET', uri: '/fixture', enabled: true }])
  viewPermitted.value = view
  const visible = new Set(['api-endpoint-dependents', ...(display ? ['api-endpoint-edit'] : [])])
  const wrapper = mount(Page, { props: { kind: 'API_ENDPOINT' }, global: { stubs, provide: { [resourcePresentationKey as symbol]: (key: string) => visible.has(key) } } })
  await flushPromises(); await openMore(wrapper)
  expect(wrapper.find('button[aria-label="编辑"]').exists()).toBe(expected);expect(wrapper.find('[role="menu"] [aria-label="编辑"]').exists()).toBe(false)
  expect(wrapper.text()).toContain('关联资源')
  expect(api.getCarrierForEdit).not.toHaveBeenCalled()
  expect(api.editCarrier).not.toHaveBeenCalled()
  wrapper.unmount()
})
it('preserves selection and shows reference rejection without retrying deletion',async()=>{
 const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.selected=[7];api.deleteCarrier.mockRejectedValueOnce({response:{status:409,data:{detail:'资源存在角色展示引用'}}})
 state.remove([7]);expect(api.confirm).toHaveBeenCalledOnce();await api.confirm.mock.calls[0]![0].onOk();await flushPromises()
 expect(api.deleteCarrier).toHaveBeenCalledWith('UI_ACTION',7);expect(state.selected).toEqual([7]);expect(wrapper.text()).toContain('角色展示引用');expect(state.deleting).toBe(false);wrapper.unmount()
})
it('does not expose deletion or batch deletion without independent permission',async()=>{
 deletePermitted.value=false;const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs}});await flushPromises()
 expect(wrapper.text()).not.toContain('批量删除');expect(wrapper.findAll('button').some(button=>actionLabel(button)==='删除')).toBe(false)
 ;(wrapper.vm.$ as any).setupState.remove([7]);expect(api.confirm).not.toHaveBeenCalled();expect(api.deleteCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it.each(['UI_ACTION', 'API_ENDPOINT'])('switches %s from browse to edit within the same drawer and form after controlled detail read', async kind => {
  const value={id:42,kind,name:'resource',title:'Resource'}
  api.listCarriers.mockResolvedValue([value]);api.getCarrierForEdit.mockResolvedValue(value)
  const wrapper=mount(Page,{props:{kind:kind as any},global:{stubs:detailStubs}})
  await flushPromises(); await clickAction(wrapper,'资源详情')
  const form=wrapper.findComponent({name:'ResourceForm'}),uid=form.vm.$.uid
  expect(form.props('readonly')).toBe(true)
  await wrapper.find('button[aria-label="切换到编辑"]').trigger('click');await flushPromises()
  expect(api.getCarrierForEdit).toHaveBeenCalledWith(kind,42)
  expect(wrapper.findComponent({name:'ResourceForm'}).vm.$.uid).toBe(uid)
  expect(wrapper.findComponent({name:'ResourceForm'}).props('readonly')).toBe(false)
  expect(wrapper.findAll('aside')).toHaveLength(1)
  wrapper.unmount()
})
it('keeps browse state when switching to edit is rejected', async()=>{
  api.listCarriers.mockResolvedValue([{id:42,kind:'API_ENDPOINT',name:'resource'}]);api.getCarrierForEdit.mockRejectedValue(new Error('403'))
  const wrapper=mount(Page,{props:{kind:'API_ENDPOINT'},global:{stubs:detailStubs}})
  await flushPromises();await clickAction(wrapper,'资源详情');await wrapper.find('button[aria-label="切换到编辑"]').trigger('click');await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).props('readonly')).toBe(true)
  expect(api.editCarrier).not.toHaveBeenCalled();wrapper.unmount()
})

it('does not reopen a closed viewer when the edit read finishes late',async()=>{
  let resolve!: (value:unknown)=>void
  api.listCarriers.mockResolvedValue([{id:42,kind:'API_ENDPOINT',name:'resource'}])
  api.getCarrierForEdit.mockReturnValue(new Promise(done=>{resolve=done}))
  const wrapper=mount(Page,{props:{kind:'API_ENDPOINT'},global:{stubs:detailStubs}})
  await flushPromises();await clickAction(wrapper,'资源详情');await wrapper.find('button[aria-label="切换到编辑"]').trigger('click')
  await wrapper.find('[data-drawer-close]').trigger('click');resolve({id:42,kind:'API_ENDPOINT',name:'resource'});await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).exists()).toBe(false);wrapper.unmount()
})

it.each([400,403])('retains editing draft on %s until explicit second save',async(status)=>{
  api.getCarrierForEdit.mockResolvedValue({id:7,kind:'UI_ACTION',title:'draft'})
  api.editCarrier.mockRejectedValueOnce({response:{status,data:{detail:'rejected'}}}).mockResolvedValueOnce(undefined)
  const wrapper=mount(Page,{props:{kind:'UI_ACTION'},global:{stubs:draftStubs}});await flushPromises()
  await clickAction(wrapper,'编辑');await flushPromises()
  const draft=wrapper.findComponent({name:'ResourceForm'}).props('value')
  await clickAction(wrapper,'提交草稿');await flushPromises()
  expect(wrapper.findComponent({name:'ResourceForm'}).props('value')).toBe(draft)
  expect(api.editCarrier).toHaveBeenCalledTimes(1)
  await clickAction(wrapper,'提交草稿');await flushPromises()
  expect(api.editCarrier).toHaveBeenCalledTimes(2)
  wrapper.unmount()
})
