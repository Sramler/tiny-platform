import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({ getMenuRequirements: vi.fn(), menuTreeAll: vi.fn(), getPermissionOptions: vi.fn() }))
const context = ref('v1'), identityScopeKey = ref('actor-platform'), readable = ref(true), writable = ref(true)
const allows = (verb: string) => verb === 'list' ? readable.value : writable.value
vi.mock('../../composables/useMenuAuthorization', () => ({ useMenuAuthorization: () => ({ context, identityScopeKey, allows,
  capture: (verb: string) => { const original = context.value, identity = identityScopeKey.value; return () => context.value === original && identityScopeKey.value === identity && allows(verb) },
}) }))
vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({ menuTreeAll: apiMocks.menuTreeAll, getMenuRequirements: apiMocks.getMenuRequirements }))
vi.mock('@tiny-platform/access-control-ui/api/permission', () => ({ getPermissionOptions: apiMocks.getPermissionOptions }))
vi.mock('ant-design-vue', () => ({ message: { error: vi.fn(), warning: vi.fn() } }))

// These tests exercise draft lifecycle and submit authorization; field-rule validation is delegated to Ant Form.
const FormStub = defineComponent({ inheritAttrs: false, setup(_, { slots, attrs, expose }) {
  expose({ validate: () => Promise.resolve() }); return () => h('form', attrs, slots.default?.())
} })
const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const Input = defineComponent({ props: ['value', 'disabled'], emits: ['update:value'], template: '<input :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />' })
const Button = defineComponent({ props: ['disabled', 'loading'], emits: ['click'], template: '<button :disabled="disabled || loading" @click="$emit(\'click\')"><slot /></button>' })
const Tree = defineComponent({ props: ['treeData'], template: '<div><span v-for="node in treeData" :key="node.id">{{ node.title }}</span></div>' })
const stubs = { 'a-descriptions': PassThrough, 'a-descriptions-item': defineComponent({ props: ['label'], template: '<div>{{ label }}<slot /></div>' }), 'a-form': FormStub, 'a-form-item': defineComponent({ props: ['help'], template: '<div><slot /><span>{{ help }}</span></div>' }), 'a-input': Input, 'a-input-number': PassThrough,
   'a-switch': defineComponent({ props: ['checked'], emits: ['update:checked'], template: '<input type="checkbox" :checked="checked" @change="$emit(\'update:checked\', $event.target.checked)" />' }), 'a-select': defineComponent({ props: ['value', 'options', 'disabled'], emits: ['update:value'], template: '<select :disabled="disabled" :value="value" @change="$emit(\'update:value\', /^[0-9]+$/.test($event.target.value) ? Number($event.target.value) : $event.target.value)"><option v-for="option in options" :value="option.value">{{option.label}}</option></select>' }), 'a-divider': PassThrough, 'a-tree-select': Tree, 'a-button': Button,
  'a-alert': { props: ['message'], template: '<div>{{ message }}</div>' }, 'a-modal': PassThrough, IconSelect: PassThrough, Icon: PassThrough }
import MenuForm from './MenuForm.vue'
const currentMenu = { id: 9, name: 'system-menu', title: '菜单管理', type: 1, url: '/fixture', enabled: true }
const edit = () => mount(MenuForm, { props: { mode: 'edit', menuData: { ...currentMenu } }, global: { stubs } })
const update = (wrapper: ReturnType<typeof edit>) => wrapper.findAll('button').find(button => button.text() === '更新')!
const titleInput = (wrapper: ReturnType<typeof edit>) => wrapper.find('input[placeholder="例如：用户治理，用于菜单和页面展示"]')

beforeEach(() => {
    vi.clearAllMocks(); context.value = 'v1'; identityScopeKey.value = 'actor-platform'; readable.value = true; writable.value = true
    apiMocks.getMenuRequirements.mockResolvedValue({ revision: '4', values: [] }); apiMocks.menuTreeAll.mockResolvedValue([{ ...currentMenu }]); apiMocks.getPermissionOptions.mockResolvedValue([])
})
describe('MenuForm draft authorization lifecycle', () => {
  it('loads current menu candidates on mount without fetching permission options for edit', async () => {
    const wrapper = edit(); await flushPromises()
    expect(apiMocks.menuTreeAll).toHaveBeenCalledTimes(1); expect(apiMocks.getPermissionOptions).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('基本信息'); expect(update(wrapper).attributes('disabled')).toBeUndefined(); wrapper.unmount()
  })
  it('preserves existing requirements when editing attributes', async () => {
    const wrapper = edit(); await flushPromises(); await update(wrapper).trigger('click'); await flushPromises()
    expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({ id: 9, definition: { name: 'system-menu', title: '菜单管理' } })
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('requirements'); wrapper.unmount()
  })
  it('revalidates current reads without overwriting a typed draft and disables submit when write is revoked', async () => {
    const wrapper = edit(); await flushPromises(); await titleInput(wrapper).setValue('未保存标题')
    context.value = 'v2'; await flushPromises()
    expect(apiMocks.menuTreeAll).toHaveBeenCalledTimes(2)
    expect((titleInput(wrapper).element as HTMLInputElement).value).toBe('未保存标题')
    writable.value = false; context.value = 'v3'; await flushPromises()
    expect(update(wrapper).attributes('disabled')).toBeDefined()
    expect((titleInput(wrapper).element as HTMLInputElement).value).toBe('未保存标题')
    expect(wrapper.emitted('submit')).toBeUndefined(); wrapper.unmount()
  })
  it('keeps current edit authorization separate from parent candidate reads', async () => {
    const wrapper = edit(); await flushPromises(); await titleInput(wrapper).setValue('网络故障草稿')
    apiMocks.menuTreeAll.mockRejectedValueOnce(new Error('network')); context.value = 'v2'; await flushPromises()
    expect(update(wrapper).attributes('disabled')).toBeUndefined(); expect(wrapper.text()).toContain('父级与引用页面候选读取失败')
    expect((titleInput(wrapper).element as HTMLInputElement).value).toBe('网络故障草稿')
    await wrapper.findAll('button').find(button => button.text() === '重新校验读取')!.trigger('click'); await flushPromises()
    expect(update(wrapper).attributes('disabled')).toBeUndefined()
    await update(wrapper).trigger('click'); await flushPromises()
    expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({ definition: { title: '网络故障草稿' } }); wrapper.unmount()
  })
  it.each(['scope'])('clears sensitive draft and rejects a delayed candidate response after %s changes', async boundary => {
    const wrapper = edit(); await flushPromises(); await titleInput(wrapper).setValue('旧作用域标题')
    let resolve!: (value: unknown) => void
    apiMocks.menuTreeAll.mockReturnValueOnce(new Promise(done => { resolve = done })); context.value = 'v2'; await flushPromises()
    if (boundary === 'read') readable.value = false
    else identityScopeKey.value = 'actor-tenant-21'
    await flushPromises(); resolve([{ id: 9, title: '迟到敏感候选' }]); await flushPromises()
    expect((titleInput(wrapper).element as HTMLInputElement).value).toBe('')
    expect(wrapper.text()).not.toContain('迟到敏感候选'); expect(wrapper.emitted('cancel')).toBeTruthy()
    expect(update(wrapper).attributes('disabled')).toBeDefined(); wrapper.unmount()
  })
  it('keeps the authorized edit draft when independent viewing no longer includes its object', async () => {
    const wrapper = edit(); await flushPromises(); await titleInput(wrapper).setValue('编辑范围内标题')
    apiMocks.menuTreeAll.mockResolvedValueOnce([]); context.value = 'v2'; await flushPromises()
    readable.value=false;await flushPromises()
    expect((titleInput(wrapper).element as HTMLInputElement).value).toBe('编辑范围内标题')
    expect(wrapper.emitted('cancel')).toBeUndefined();expect(update(wrapper).attributes('disabled')).toBeUndefined()
    await wrapper.setProps({readReady:false});await flushPromises()
    expect(update(wrapper).attributes('disabled')).toBeDefined()
    await update(wrapper).trigger('click');expect(wrapper.emitted('submit')).toBeUndefined();wrapper.unmount()
  })
})

it.each([0,1])('blocks mixed identifiers in both create and edit for menu type %s', async type=>{
  for(const mode of ['create','edit'] as const){
    const wrapper=mount(MenuForm,{props:{mode,menuData:{...currentMenu,type,name:'mixed.Name'}},global:{stubs}})
    await flushPromises()
    await wrapper.find('input[placeholder="例如：用户治理，用于菜单和页面展示"]').setValue('测试名称')
    await wrapper.find('input[placeholder="例如：user-governance"]').setValue('mixed.Name')
    const submit=wrapper.findAll('button').find(button=>button.text().includes('创建')||button.text().includes('更新')||button.text().includes('保存'))!
    await submit.trigger('click');await flushPromises()
    expect(wrapper.emitted('submit')).toBeUndefined()
    wrapper.unmount()
  }
})

it('creates an explicitly selected page without inferring its type from component text', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([]); apiMocks.getPermissionOptions.mockResolvedValue([])
  const wrapper = mount(MenuForm, { props: { mode: 'create' }, global: { stubs } })
  await flushPromises()
  await wrapper.find('select').setValue('1')
  await wrapper.find('input[placeholder="例如：user-governance"]').setValue('explicit-page')
  await titleInput(wrapper).setValue('显式页面')
  await wrapper.find('input[placeholder="例如：/platform/users/governance"]').setValue('/explicit-page')
  await wrapper.findAll('button').find(button => button.text() === '创建')!.trigger('click')
  await flushPromises()
  expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({ definition: { type: 1, name: 'explicit-page' } })
  wrapper.unmount()
})


it('maps positive navigation display to hidden without clearing retained icon settings', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([{ ...currentMenu }])
  const wrapper = mount(MenuForm, { props: { mode: 'edit', menuData: { ...currentMenu, hidden: true, icon: 'setting', showIcon: true, functionModule: { code: 'tenant-user-management', name: '租户用户管理', reference: false } } }, global: { stubs } })
  await flushPromises()
  const toggle = wrapper.find('input[aria-label="导航显示"]')
  expect((toggle.element as HTMLInputElement).checked).toBe(false)
  await toggle.setValue(true)
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({ definition: { hidden: false, icon: 'setting', showIcon: true } })
  expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('definition.functionModule')
  await toggle.setValue(false)
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')?.[1]?.[0]).toMatchObject({ definition: { hidden: true, icon: 'setting', showIcon: true } })
  wrapper.unmount()
})


it('retains route-tab presentation in the edit payload', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([{ ...currentMenu },{...currentMenu,id:8}])
  const wrapper=mount(MenuForm,{props:{mode:'edit',menuData:{...currentMenu,presentation:'TAB',parentId:8}},global:{stubs}})
  await flushPromises()
  expect(wrapper.findAll('select')[1]?.element.value).toBe('TAB')
  await update(wrapper).trigger('click');await flushPromises()
  expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({definition:{presentation:'TAB',parentId:8,type:1}})
  wrapper.unmount()
})


it.each(['create','edit'] as const)('keeps business permissions outside the %s attribute form', async mode => {
  apiMocks.getMenuRequirements.mockClear()
  const wrapper=mount(MenuForm,{props:{mode,menuData:{...currentMenu}},global:{stubs}})
  await flushPromises()
  expect(wrapper.text()).not.toContain('访问权限')
  expect(apiMocks.getMenuRequirements).not.toHaveBeenCalled()
  await wrapper.findAll('button').find(button=>button.text()===(mode==='create'?'创建':'更新'))!.trigger('click')
  await flushPromises()
  expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('requirements')
  wrapper.unmount()
})

it('shows a read-only resource summary and its visible incoming tabs', async () => {
  const wrapper = mount(MenuForm, { props: { mode: 'edit', readonly: true,
    menuData: { ...currentMenu, referencedBy: [{ id: 12, title: '组织角色页签', url: '/org/roles' }] } }, global: { stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain('入口类型独立页面')
  expect(wrapper.text()).toContain('引用此页面的页签组织角色页签 /org/roles')
  expect(wrapper.find('form').exists()).toBe(false)
  expect(wrapper.find('input,select,.form-actions').exists()).toBe(false)
  await (wrapper.vm.$ as any).setupState.handleSubmit()
  expect(wrapper.emitted('submit')).toBeUndefined()
  wrapper.unmount()
})

const parentPage = { ...currentMenu, id: 5, title: '组织治理', url: '/org' }
const targetA = { ...currentMenu, id: 21, title: '角色管理', url: '/system/role', reusableContent: true }
const targetB = { ...currentMenu, id: 22, title: '菜单管理', url: '/system/menu', reusableContent: true }
const routeTab = { ...currentMenu, parentId: 5, url: '/org/resources', presentation: 'TAB' as const }

it('requires an enabled standalone parent when switching a page into a route tab', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([{ ...parentPage, type: 0 }])
  const wrapper = mount(MenuForm, { props: { mode: 'edit', menuData: { ...currentMenu, parentId: 5 } }, global: { stubs } })
  await flushPromises()
  await wrapper.findAll('select')[1]!.setValue('TAB')
  expect(update(wrapper).attributes('disabled')).toBeDefined()
  await update(wrapper).trigger('click')
  expect(wrapper.emitted('submit')).toBeUndefined()
  wrapper.unmount()
})

it('creates a reference to a registered standalone page without copying its component or permissions', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([{ ...parentPage, reusableContent: true }, targetA, targetB, { ...targetA, id: 41, enabled: false },
    { ...targetA, id: 42, projectionKind: 'STRUCTURAL_ANCESTOR' }, { ...targetA, id: 43, presentation: 'TAB' }])
  const wrapper = mount(MenuForm, { props: { mode: 'create', menuData: { ...routeTab, component: '/old', redirect: '/old' } }, global: { stubs } })
  await flushPromises()
  await wrapper.get('[aria-label="页签内容"]').setValue('PAGE')
  const save = wrapper.findAll('button').find(button => button.text() === '创建')!
  expect(save.attributes('disabled')).toBeDefined()
  const picker = wrapper.get('[aria-label="引用页面"]')
  expect(picker.findAll('option').map(option => option.attributes('value'))).toEqual(['21', '22'])
  await picker.setValue('21')
  const route = wrapper.get('input[aria-label="导航路由"]')
  await route.setValue('//external')
  expect(save.attributes('disabled')).toBeDefined()
  expect(wrapper.text()).toContain('请输入固定的站内路由')
  await route.setValue('/org/resources')
  expect(save.attributes('disabled')).toBeUndefined()
  await save.trigger('click'); await flushPromises()
  const payload = wrapper.emitted('submit')?.[0]?.[0]
  expect(payload).toMatchObject({ definition: { contentSource: 'PAGE', contentPageId: 21, parentId: 5, component: '', redirect: '' } })
  expect(payload).not.toHaveProperty('definition.expectedContentPageId')
  expect(payload).not.toHaveProperty('requirements')
  wrapper.unmount()
})

it('retains the original page on an attribute edit and compares against the original target on rebind or detach', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([parentPage, targetA, targetB])
  const wrapper = mount(MenuForm, { props: { mode: 'edit', menuData: { ...routeTab, contentPage: targetA } }, global: { stubs } })
  await flushPromises()
  expect((wrapper.get('[aria-label="页签内容"]').element as HTMLSelectElement).value).toBe('PAGE')
  await titleInput(wrapper).setValue('组织角色')
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('definition.contentSource')
  await wrapper.get('[aria-label="引用页面"]').setValue('22')
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')?.[1]?.[0]).toMatchObject({ definition: { contentSource: 'PAGE', contentPageId: 22, expectedContentPageId: 21 } })
  await wrapper.get('[aria-label="页签内容"]').setValue('OWN')
  await wrapper.get('input[placeholder^="请输入Vue组件路径"]').setValue('pages/Org.vue')
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')?.[2]?.[0]).toMatchObject({ definition: { contentSource: 'OWN', expectedContentPageId: 21, component: 'pages/Org.vue' } })
  wrapper.unmount()
})

it('keeps a redacted existing reference intact and allows edits to other resource fields', async () => {
  apiMocks.menuTreeAll.mockResolvedValue([parentPage])
  const wrapper = mount(MenuForm, { props: { mode: 'edit', menuData: { ...routeTab, contentPage: {} } }, global: { stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain('引用页面不可见')
  expect(wrapper.get('[aria-label="页签内容"]').attributes('disabled')).toBeDefined()
  expect(wrapper.find('[aria-label="引用页面"]').exists()).toBe(false)
  await update(wrapper).trigger('click'); await flushPromises()
  expect(wrapper.emitted('submit')).toHaveLength(1)
  expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('definition.contentSource')
  wrapper.unmount()
})
