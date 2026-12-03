import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const state = vi.hoisted(() => ({ keys: { value: [] as string[] }, user: { value: {} as Record<string, unknown> }, violations: vi.fn(), roles: vi.fn(), hierarchy: vi.fn(), create: vi.fn(), remove: vi.fn(), confirm: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: state.user }) }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({ useUiActionProjection: () => ({ visible: (key: string) => state.keys.value.includes(key) }) }))
vi.mock('@tiny-platform/access-control-ui/api/role', () => ({ getAllRoles: state.roles }))
vi.mock('@tiny-platform/access-control-ui/api/roleConstraint', () => ({
  listViolations: state.violations, listHierarchies: state.hierarchy,
  createHierarchy: state.create, deleteHierarchy: state.remove, listMutexes: vi.fn(), createMutex: vi.fn(), deleteMutex: vi.fn(),
  listPrerequisites: vi.fn(), createPrerequisite: vi.fn(), deletePrerequisite: vi.fn(),
  listCardinalities: vi.fn(), createCardinality: vi.fn(), deleteCardinality: vi.fn(),
}))
vi.mock('ant-design-vue', () => ({ message: { error: vi.fn(), success: vi.fn() }, Modal: { confirm: state.confirm } }))
import RoleConstraint from './RoleConstraint.vue'

const slots = { template: '<div><slot /></div>' }
const stubs = Object.fromEntries(['a-tabs', 'a-tab-pane', 'a-form', 'a-form-item', 'a-button', 'a-tooltip'].map(name => [name, slots]))
function page() { return mount(RoleConstraint, { global: { stubs: { ...stubs, 'a-button': { template: '<button><slot /></button>' }, 'a-table': { props: ['dataSource'], template: `<div><div v-for="record in dataSource"><slot name="bodyCell" :column="{dataIndex:'action'}" :record="record" /></div></div>` }, 'a-input': true, 'a-select': true, 'a-select-option': true, 'a-input-number': true, 'a-pagination': true, 'a-modal': true } } }) }

describe('tenant violation policy projection', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    state.keys = ref(['hierarchy', 'mutex', 'prerequisite', 'cardinality', 'violations', 'hierarchy-create', 'hierarchy-delete'])
    state.user = ref({ userId: 7, activeTenantId: 21, activeScopeType: 'TENANT', activeScopeId: 21, permissionsVersion: '1', authorities: ['access:role-constraint:violations:read'] })
    state.violations.mockResolvedValue({ content: [], totalElements: 0 })
  })
  it('allows independent violation access without reading constraint rules or roles', async () => {
    const wrapper = page()
    await flushPromises()
    expect(wrapper.text()).not.toContain('约束管理需要额外授权')
    expect(state.violations).toHaveBeenCalled()
    expect(state.roles).not.toHaveBeenCalled()
    expect(state.hierarchy).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('clears and ignores results from an earlier tenant authorization version', async () => {
    let finish!: (value: unknown) => void
    state.violations.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = page()
    await flushPromises()
    state.user.value = { ...state.user.value, permissionsVersion: '2' }
    await flushPromises()
    finish({ content: [{ id: 1, details: 'old evidence' }], totalElements: 1 })
    await flushPromises()
    const view = wrapper.vm as unknown as { violations: unknown[]; violationPagination: { total: number } }
    expect(view.violations).toEqual([])
    expect(view.violationPagination.total).toBe(0)
    wrapper.unmount()
  })
  it('drops delayed rule and role results after the active authorization version changes', async () => {
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role:list'] }
    let oldRule!: (value: unknown) => void
    let oldRoles!: (value: unknown) => void
    state.hierarchy.mockResolvedValue([]).mockImplementationOnce(() => new Promise(resolve => { oldRule = resolve }))
    state.roles.mockResolvedValue([]).mockImplementationOnce(() => new Promise(resolve => { oldRoles = resolve }))
    const wrapper = page()
    await flushPromises()
    state.user.value = { ...state.user.value, permissionsVersion: '2' }
    await flushPromises()
    oldRule([{ childRoleId: 2, parentRoleId: 1 }]); oldRoles([{ id: 2, name: 'old role' }])
    await flushPromises()
    const view = wrapper.vm as unknown as { hierarchies: unknown[]; roleOptions: unknown[] }
    expect(view.hierarchies).toEqual([]); expect(view.roleOptions).toEqual([])
    wrapper.unmount()
  })

  it('does not request a role catalog when only constraint reads are granted', async () => {
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read'] }
    state.hierarchy.mockResolvedValue([])
    const wrapper = page()
    await flushPromises()
    expect(state.hierarchy).toHaveBeenCalled(); expect(state.roles).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not submit a confirmation opened under an older authorization context', async () => {
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role-constraint:update'] }
    state.hierarchy.mockResolvedValue([])
    const wrapper = page(); await flushPromises()
    const view = wrapper.vm as unknown as { confirmDelete: (kind: string, row: unknown) => void }
    view.confirmDelete('hierarchy', { childRoleId: 2, parentRoleId: 1 })
    const confirmation = state.confirm.mock.calls[0]![0]
    state.user.value = { ...state.user.value, permissionsVersion: '2' }; await flushPromises()
    await confirmation.onOk()
    expect(state.remove).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('does not let a delayed write completion refresh a different authorization context', async () => {
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role-constraint:update'] }
    state.hierarchy.mockResolvedValue([])
    let complete!: () => void
    state.create.mockImplementationOnce(() => new Promise<void>(resolve => { complete = resolve }))
    const wrapper = page(); await flushPromises()
    const view = wrapper.vm as unknown as { hierarchyForm: { childRoleId: number; parentRoleId: number }; hierarchyModalVisible: boolean; submitting: boolean; submitHierarchy: () => Promise<void> }
    view.hierarchyForm = { childRoleId: 2, parentRoleId: 1 }; view.hierarchyModalVisible = true
    const pending = view.submitHierarchy()
    state.user.value = { ...state.user.value, permissionsVersion: '2' }; await flushPromises()
    const reads = state.hierarchy.mock.calls.length
    complete(); await pending; await flushPromises()
    expect(state.hierarchy).toHaveBeenCalledTimes(reads)
    expect(view.hierarchyModalVisible).toBe(false); expect(view.submitting).toBe(false)
    wrapper.unmount()
  })

  it('does not load unselected tabs even when business reads exist', async () => {
    state.keys.value = []
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role:list', 'access:role-constraint:violations:read'] }
    const wrapper = page(); await flushPromises()
    expect(state.hierarchy).not.toHaveBeenCalled()
    expect(state.roles).not.toHaveBeenCalled()
    expect(state.violations).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('keeps a selected read tab but hides unselected mutation entries', async () => {
    state.keys.value = ['hierarchy']
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role-constraint:update'] }
    state.hierarchy.mockResolvedValue([])
    const wrapper = page(); await flushPromises()
    expect(state.hierarchy).toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('新建')
    wrapper.unmount()
  })

  it('rejects an open delete confirmation after its display selection disappears', async () => {
    state.keys.value = ['hierarchy', 'hierarchy-delete']
    state.user.value = { ...state.user.value, authorities: ['access:role-constraint:read', 'access:role-constraint:update'] }
    state.hierarchy.mockResolvedValue([{childRoleId: 2, parentRoleId: 1}])
    const wrapper = page(); await flushPromises()
    const button = wrapper.findAll('button').find(item => item.text() === '删除')!
    await button.trigger('click')
    const confirmation = state.confirm.mock.calls[0]![0]
    state.keys.value = ['hierarchy']; await flushPromises()
    expect(wrapper.findAll('button').some(item => item.text() === '删除')).toBe(false)
    await confirmation.onOk()
    expect(state.remove).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
