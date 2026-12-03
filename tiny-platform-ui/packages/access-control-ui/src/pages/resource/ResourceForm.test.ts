import { mount, flushPromises } from '@vue/test-utils'
import { ref, defineComponent } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
import { Form as AntForm, Input as AntInput } from 'ant-design-vue'
const context = ref('v1'), identityScopeKey = ref('actor-platform'), canRead = ref(true), canWrite = ref(true)
beforeEach(() => { context.value = 'v1'; identityScopeKey.value = 'actor-platform'; canRead.value = true; canWrite.value = true })
const carrierMocks = vi.hoisted(() => ({ list: vi.fn().mockResolvedValue([]), requirements: vi.fn().mockResolvedValue({ revision: '0', values: [] }) }))
vi.mock('../../api/carrier', () => ({ listCarriers: carrierMocks.list, getCarrierRequirements: carrierMocks.requirements }))
vi.mock('../../composables/useCarrierAuthorization', () => ({ useCarrierAuthorization: () => ({ context, identityScopeKey, capture: () => () => canRead.value, allows: (_kind: string, verb: string) => ['list', 'view'].includes(verb) ? canRead.value : canWrite.value }) }))
vi.mock('../../composables/useMenuAuthorization', () => ({ useMenuAuthorization: () => ({ allows: () => false, capture: () => () => false }) }))
vi.mock('../../api/menu', () => ({ menuTreeAll: vi.fn() }))
import Form from './ResourceForm.vue'
const Select = defineComponent({ props: ['value', 'options', 'disabled'], emits: ['update:value', 'change'], template: '<select :disabled="disabled" :value="value" @change="$emit(\'update:value\', options.find(option => String(option.value) === $event.target.value)?.value); $emit(\'change\', options.find(option => String(option.value) === $event.target.value)?.value)"><option v-for="option in options" :key="option.value" :value="option.value">{{ option.label }}</option></select>' })
const stubs = {
  'a-form': AntForm,
  'a-form-item': { template: '<div><slot /></div>' }, 'a-input': AntInput, 'a-select': Select, 'a-switch': true, 'a-alert': true, 'a-input-number': true,
  'a-button': { template: '<button><slot /></button>' },
}
it('submits only the typed endpoint definition without owner or requirement fields', async () => {
  const wrapper = mount(Form, { props: { kind: 'API_ENDPOINT', value: { id: 7, kind: 'API_ENDPOINT', tenantId: 21, name: 'endpoint', title: 'Endpoint', uri: '/fixture/{id}', method: 'GET', enabled: true } }, global: { stubs } })
  await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')).toEqual([[{ name: 'endpoint', title: 'Endpoint', uri: '/fixture/{id}', method: 'GET', enabled: true }]])
  wrapper.unmount()
})
it('preserves the menu relationship when editing a UI action definition', async () => {
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', value: { id: 7, kind: 'UI_ACTION', tenantId: null, name: 'action', title: 'Action', actionKey: 'view', pagePath: '/fixture', parentMenuId: 4, sort: 2, enabled: false } }, global: { stubs } })
  await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')).toEqual([[{ presentationKind: 'UI_ACTION', name: 'action', title: 'Action', actionKey: 'view', pagePath: '/fixture', parentMenuId: 4, parentUiActionId: null, sort: 2, enabled: false }]])
  wrapper.unmount()
})
it('edits already authorized API content without an independent view capability',async()=>{
  canRead.value=false;canWrite.value=true
  const wrapper=mount(Form,{props:{kind:'API_ENDPOINT',readReady:true,value:{id:7,kind:'API_ENDPOINT',tenantId:null,name:'endpoint',title:'Endpoint',uri:'/fixture/{id}',method:'GET',enabled:true}},global:{stubs}})
  await flushPromises();await wrapper.find('form').trigger('submit');await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({name:'endpoint',uri:'/fixture/{id}'})
  canWrite.value=false;await flushPromises()
  expect(wrapper.find('button[html-type="submit"]').attributes('disabled')).toBeDefined()
  wrapper.unmount()
})

it('loads same-page parent candidates and excludes self and descendants', async () => {
  carrierMocks.list.mockResolvedValueOnce([
    { id: 8, presentationKind: 'TAB', parentMenuId: 4, pagePath: '/fixture', title: '页签', actionKey: 'list', enabled: true },
    { id: 7, parentMenuId: 4, pagePath: '/fixture', title: '自身', actionKey: 'view', enabled: true },
    { id: 9, parentMenuId: 4, pagePath: '/fixture', parentUiActionId: 7, title: '子项', enabled: true },
    { id: 10, parentMenuId: 4, pagePath: '/elsewhere', title: '其他页面', enabled: true },
  ])
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', value: { id: 7, kind: 'UI_ACTION', tenantId: null, name: 'action', title: 'Action', actionKey: 'view', pagePath: '/fixture', parentMenuId: 4, parentUiActionId: 8, sort: 2, enabled: true } }, global: { stubs } })
  await flushPromises()
  expect(wrapper.findAllComponents(Select).at(-1)!.props('options')).toEqual([{ value: 8, label: '页签 (list)' }])
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({ parentUiActionId: 8 })
  expect(wrapper.find('input[placeholder="选择所属页面后自动显示"]').attributes('readonly')).toBeDefined()
  expect(wrapper.emitted('save')?.at(-1)?.[0]).toMatchObject({ pagePath: '/fixture', parentUiActionId: 8 })
  wrapper.unmount()
})
it('preserves an existing parent when candidate reading fails', async () => {
  carrierMocks.list.mockRejectedValueOnce(new Error('denied'))
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', value: { id: 7, kind: 'UI_ACTION', tenantId: null, name: 'action', title: 'Action', actionKey: 'view', pagePath: '/fixture', parentMenuId: 4, parentUiActionId: 8, sort: 2, enabled: true } }, global: { stubs } })
  await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({ parentUiActionId: 8 })
  wrapper.unmount()
})

it('creates an explicit tab attached directly to the selected page', async () => {
  carrierMocks.list.mockResolvedValueOnce([{ id: 8, presentationKind: 'TAB', parentMenuId: 4, pagePath: '/fixture', title: '页签', actionKey: 'list', enabled: true }])
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', initialPage: { id: 4, path: '/fixture' } }, global: { stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain('直接入口')
  await wrapper.find('input[placeholder="例如：identity-password-reset"]').setValue('fixture-tab')
  await wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').setValue('测试页签')
  await wrapper.findAll('input')[2]!.setValue('tab')
  await wrapper.findAll('select').at(-1)!.setValue('8')
  await wrapper.findAll('select')[0]!.setValue('TAB')
  await flushPromises()
  expect(wrapper.findAllComponents(Select)).toHaveLength(2)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({ presentationKind: 'TAB', parentMenuId: 4, parentUiActionId: null })
  wrapper.unmount()
})

it.each([true, false])('locks the deployed binding fields on both ends while allowing display edits (source=%s)', async source => {
  const value = { id: 7, kind: 'UI_ACTION' as const, tenantId: null, name: 'submit', title: '申请', actionKey: 'submit',
    parentMenuId: 4, pagePath: '/fixture', enabled: true, functionReference: source, functionReferenceFixed: true,
    referenceTarget: source ? { id: 9, name: 'submit-approval', title: '发起申请', pageTitle: '平台角色赋权审批' } : null }
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', value }, global: { stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain(source ? '平台角色赋权审批 › 发起申请' : '直接入口')
  expect(wrapper.get('input[placeholder="例如：identity-password-reset"]').attributes('readonly')).toBeDefined()
  expect(wrapper.get('input[placeholder="例如 create、view-history"]').attributes('readonly')).toBeDefined()
  expect(wrapper.findAll('select').every(select => select.element.disabled)).toBe(true)
  const title = wrapper.get('input[placeholder="例如：重置账号密码，供用户识别"]')
  expect(title.attributes('readonly')).toBeUndefined()
  await title.setValue('变更名称')
  await wrapper.get('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({ title: '变更名称', name: 'submit', actionKey: 'submit', parentMenuId: 4 })
  expect(wrapper.emitted('save')?.[0]?.[0]).not.toHaveProperty('referenceTarget')
  await wrapper.setProps({ readReady: false })
  expect(wrapper.text()).not.toContain('平台角色赋权审批')
  wrapper.unmount()
})
it('excludes ordinary buttons and nested or disabled tabs from parent candidates', async () => {
  carrierMocks.list.mockResolvedValueOnce([
    { id: 8, presentationKind: 'TAB', parentMenuId: 4, pagePath: '/fixture', title: '页签', actionKey: 'list', enabled: true },
    { id: 9, presentationKind: 'UI_ACTION', parentMenuId: 4, pagePath: '/fixture', enabled: true },
    { id: 10, presentationKind: 'TAB', parentUiActionId: 8, parentMenuId: 4, pagePath: '/fixture', enabled: true },
    { id: 11, presentationKind: 'TAB', parentMenuId: 4, pagePath: '/fixture', enabled: false },
  ])
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', initialPage: { id: 4, path: '/fixture' } }, global: { stubs } })
  await flushPromises()
  expect(wrapper.findAllComponents(Select).at(-1)!.props('options')).toEqual([{ value: 8, label: '页签 (list)' }])
  wrapper.unmount()
})

it('submits through the real Ant form finish event with its model attached', async () => {
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', initialPage: { id: 4, path: '/fixture' } }, global: { stubs } })
  await flushPromises()
  await wrapper.find('input[placeholder="例如：identity-password-reset"]').setValue('fixture-tab')
  await wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').setValue('测试页签')
  await wrapper.findAll('input')[2]!.setValue('tab')
  await wrapper.findAll('select')[0]!.setValue('TAB')
  await flushPromises()
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).toMatchObject({ presentationKind: 'TAB', parentMenuId: 4, parentUiActionId: null })
  wrapper.unmount()
})

it('retains a typed draft on ordinary authorization refresh but clears it when read is revoked', async () => {
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION', initialPage: { id: 4, path: '/fixture' } }, global: { stubs } })
  await flushPromises()
  await wrapper.find('input[placeholder="例如：identity-password-reset"]').setValue('draft-action')
  await wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').setValue('草稿标题')
  context.value = 'v2'; await flushPromises()
  expect((wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').element as HTMLInputElement).value).toBe('草稿标题')
  canWrite.value = false; context.value = 'v3'; await flushPromises()
  expect(wrapper.find('button[html-type="submit"]').attributes('disabled')).toBeDefined()
  expect((wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').element as HTMLInputElement).value).toBe('草稿标题')
  canRead.value = false; context.value = 'v4'; await flushPromises()
  expect((wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').element as HTMLInputElement).value).toBe('')
  expect(wrapper.emitted('save')).toBeUndefined()
  wrapper.unmount()
})
it('clears a typed draft when the stable identity or exact scope changes', async () => {
  const wrapper = mount(Form, { props: { kind: 'UI_ACTION' }, global: { stubs } })
  await flushPromises(); await wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').setValue('旧作用域草稿')
  identityScopeKey.value = 'actor-tenant-21'; context.value = 'v2'; await flushPromises()
  expect((wrapper.find('input[placeholder="例如：重置账号密码，供用户识别"]').element as HTMLInputElement).value).toBe('')
  wrapper.unmount()
})

it('explains display names, stable identifiers and endpoint paths without mixing permissions', async () => {
  const wrapper = mount(Form, { props: { kind: 'API_ENDPOINT' }, global: { stubs: { ...stubs, 'a-form-item': { props: ['label', 'extra'], template: '<label>{{label}}<slot/><small>{{extra}}</small></label>' } } } })
  await flushPromises()
  expect(wrapper.text()).toContain('资源名称')
  expect(wrapper.text()).toContain('资源标识')
  expect(wrapper.findComponent({ name: 'FieldHint' }).props('text')).toContain('不是权限标识')
  expect(wrapper.findAllComponents({ name: 'FieldHint' }).at(-1)!.props('text')).toContain('后端真实映射模板')
  expect(wrapper.text()).not.toContain('所属页面路由')
  wrapper.unmount()
})

it.each(['identity.global.read', 'CamelName', 'double--dash', 'resource_name'])('rejects noncanonical resource identifiers: %s', async name => {
  const wrapper = mount(Form, { props: { kind: 'API_ENDPOINT', value: { id: 7, kind: 'API_ENDPOINT', tenantId: null, name, title: 'Endpoint', uri: '/fixture/{id}', method: 'GET', enabled: true } }, global: { stubs } })
  await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')).toBeUndefined()
  wrapper.unmount()
})

it.each(['TAB', 'UI_ACTION'] as const)('rejects invalid name and action key for %s while retaining input', async presentationKind => {
  for (const invalid of [{name:'mixed.Name',actionKey:'create'},{name:'canonical',actionKey:'bad_Key'}]) {
    const value={id:7,kind:'UI_ACTION' as const,tenantId:null,title:'Draft',pagePath:'/fixture',parentMenuId:4,sort:0,enabled:true,presentationKind,...invalid}
    const wrapper=mount(Form,{props:{kind:'UI_ACTION',value},global:{stubs}})
    await flushPromises();await wrapper.find('form').trigger('submit');await flushPromises()
    expect(wrapper.emitted('save')).toBeUndefined()
    expect(wrapper.find('input[placeholder="例如：identity-password-reset"]').element).toHaveProperty('value',invalid.name)
    wrapper.unmount()
  }
})

it('rejects both tabs and buttons without an owning page', async () => {
  for (const presentationKind of ['TAB', 'UI_ACTION'] as const) {
    const wrapper = mount(Form, { props: { kind: 'UI_ACTION', value: { id: 7, kind: 'UI_ACTION', tenantId: null, name: 'orphan', title: '未归属', actionKey: 'orphan', pagePath: '/fixture', presentationKind, enabled: true } }, global: { stubs } })
    await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(wrapper.emitted('save')).toBeUndefined()
    wrapper.unmount()
  }
})

it.each(['UI_ACTION', 'API_ENDPOINT'] as const)('shows a readonly permission summary without adding it to the %s write payload', async kind => {
  carrierMocks.requirements.mockClear()
  const value={id:7,kind,tenantId:null,name:'fixture',title:'Fixture',enabled:true,actionKey:'view',pagePath:'/fixture',parentMenuId:4,sort:0,uri:'/fixture',method:'GET'}
  const wrapper=mount(Form,{props:{kind,value},global:{stubs}})
  await flushPromises()
  expect(wrapper.text()).not.toContain('访问权限')
  expect(carrierMocks.requirements).toHaveBeenCalledWith(kind,7)
  await wrapper.find('form').trigger('submit');await flushPromises()
  expect(wrapper.emitted('save')?.[0]?.[0]).not.toHaveProperty('requirements')
  wrapper.unmount()
})

it.each(['UI_ACTION', 'API_ENDPOINT'] as const)('keeps %s browse form readonly and rejects synthetic submission', async kind => {
  const wrapper = mount(Form, { props: { kind, readonly: true, value: { id:7, kind, tenantId:null, name:'resource', title:'Resource', actionKey:'edit', parentMenuId:4, pagePath:'/fixture', uri:'/fixture', method:'GET', enabled:true } }, global:{stubs} })
  await flushPromises()
  expect(wrapper.findComponent(AntForm).props('disabled')).toBe(true)
  expect(wrapper.find('input[placeholder="例如：identity-password-reset"]').attributes('readonly')).toBeDefined()
  expect(wrapper.find('.form-actions').exists()).toBe(false)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(wrapper.emitted('save')).toBeUndefined()
  wrapper.unmount()
})
