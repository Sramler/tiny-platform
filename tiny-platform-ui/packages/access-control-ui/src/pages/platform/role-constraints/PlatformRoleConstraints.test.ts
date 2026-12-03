import { mount } from '@vue/test-utils'
import { computed, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const platformConstraintMocks = vi.hoisted(() => ({
  listPlatformHierarchies: vi.fn(),
  listPlatformMutexes: vi.fn(),
  listPlatformPrerequisites: vi.fn(),
  listPlatformCardinalities: vi.fn(),
  listPlatformViolations: vi.fn(),
}))

const platformRoleMocks = vi.hoisted(() => ({
  listPlatformRoleOptions: vi.fn(),
}))

const scopeMocks = vi.hoisted(() => ({
  isPlatformScope: { value: false },
}))

const authMocks = vi.hoisted(() => ({
  token: 't-tenant',
  version: { value: '1' },
}))

const projected = vi.hoisted(() => ({ keys: { value: null as string[] | null } }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({
    visible: (key: string) => projected.keys.value === null || projected.keys.value.includes(key),
    loading: ref(false), failed: ref(false), refresh: vi.fn(),
  }),
}))

const antDesignMocks = vi.hoisted(() => ({
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  Modal: { confirm: vi.fn() },
}))

const routerMocks = vi.hoisted(() => ({
  replace: vi.fn(),
}))

const routeState = vi.hoisted(() => ({
  path: '/platform/role-constraints/hierarchy',
  query: {} as Record<string, unknown>,
}))

vi.mock('@tiny-platform/access-control-ui/api/platformRoleConstraint', () => ({
  listPlatformHierarchies: platformConstraintMocks.listPlatformHierarchies,
  listPlatformMutexes: platformConstraintMocks.listPlatformMutexes,
  listPlatformPrerequisites: platformConstraintMocks.listPlatformPrerequisites,
  listPlatformCardinalities: platformConstraintMocks.listPlatformCardinalities,
  listPlatformViolations: platformConstraintMocks.listPlatformViolations,
  createPlatformHierarchy: vi.fn(),
  deletePlatformHierarchy: vi.fn(),
  createPlatformMutex: vi.fn(),
  deletePlatformMutex: vi.fn(),
  createPlatformPrerequisite: vi.fn(),
  deletePlatformPrerequisite: vi.fn(),
  createPlatformCardinality: vi.fn(),
  deletePlatformCardinality: vi.fn(),
}))

vi.mock('@tiny-platform/access-control-ui/api/platform-role', () => ({
  listPlatformRoleOptions: platformRoleMocks.listPlatformRoleOptions,
}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({
    isPlatformScope: computed(() => scopeMocks.isPlatformScope.value),
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: {
      get value() {
        const permissions = authMocks.token === 't-platform-view'
          ? ['access:role-constraint:read', 'access:role-constraint:violations:read', 'platform:role:catalog:read']
          : authMocks.token === 't-platform-edit'
            ? ['access:role-constraint:update', 'platform:role:catalog:read']
            : authMocks.token === 't-platform-violation'
              ? ['access:role-constraint:violations:read']
              : []
        return { userId: 7, activeScopeType: 'PLATFORM', authorities: permissions, permissionsVersion: authMocks.version.value }
      },
    },
  }),
}))

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => routerMocks,
}))

vi.mock('ant-design-vue', () => ({
  message: antDesignMocks.message,
  Modal: antDesignMocks.Modal,
}))

import PlatformRoleConstraints from './PlatformRoleConstraints.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

function createStubs() {
  return {
    'a-card': { template: '<div><slot /></div>' },
    'a-tabs': {
      props: ['activeKey'],
      emits: ['change'],
      template:
        '<div class="tabs-stub" :data-active-key="activeKey"><button class="tab-change" @click="$emit(\'change\', \'mutex\')">切换互斥约束</button><slot /></div>',
    },
    'a-tab-pane': { template: '<div><slot /></div>' },
    'a-table': { template: '<div />' },
    'a-button': { template: '<button @click="$emit(\'click\')"><slot /></button>' },
    'a-tooltip': { template: '<span><slot /></span>' },
    'a-modal': { template: '<div />' },
    'a-form': { template: '<form><slot /></form>' },
    'a-form-item': { template: '<div><slot /></div>' },
    'a-input': { template: '<input />' },
    'a-select': { template: '<select />' },
    'a-select-option': { template: '<option />' },
    'a-input-number': { template: '<input />' },
    'a-pagination': { template: '<div />' },
    'a-empty': { props: ['description'], template: '<div>{{ description }}</div>' },
    'a-alert': { template: '<div><slot name="action" /></div>' },
    'a-spin': { template: '<span />' },
    'a-tag': { template: '<span><slot /></span>' },
  }
}

describe('PlatformRoleConstraints.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    scopeMocks.isPlatformScope.value = false
    authMocks.token = 't-tenant'
    authMocks.version = ref('1')
    projected.keys = ref<string[] | null>(null)
    routerMocks.replace.mockReset()
    routeState.path = '/platform/role-constraints/hierarchy'
    routeState.query = {}
    platformConstraintMocks.listPlatformHierarchies.mockResolvedValue([])
    platformConstraintMocks.listPlatformViolations.mockResolvedValue({ content: [], totalElements: 0 })
    platformRoleMocks.listPlatformRoleOptions.mockResolvedValue([])
  })

  it('does not call platform role-constraint APIs when not in platform scope', async () => {
    authMocks.token = 't-platform-view'
    const wrapper = mount(PlatformRoleConstraints, {
      global: {
        stubs: createStubs(),
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('PLATFORM 作用域')
    expect(platformConstraintMocks.listPlatformHierarchies).not.toHaveBeenCalled()
    expect(platformRoleMocks.listPlatformRoleOptions).not.toHaveBeenCalled()
  })

  it('does not render or fetch unselected tabs even with role constraint authority', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-view'
    projected.keys.value = []
    const wrapper = mount(PlatformRoleConstraints, { global: { stubs: createStubs() } })
    await flushPromises()
    expect(wrapper.text()).toContain('当前没有可用的角色约束页签')
    expect(wrapper.find('.tabs-stub').exists()).toBe(false)
    expect(platformConstraintMocks.listPlatformHierarchies).not.toHaveBeenCalled()
    expect(platformRoleMocks.listPlatformRoleOptions).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('falls back to the selected tab and gates its create and delete independently', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-edit'
    projected.keys.value = ['mutex', 'hierarchy-create', 'mutex-delete']
    const wrapper = mount(PlatformRoleConstraints, { global: { stubs: createStubs() } })
    await flushPromises()
    expect(wrapper.find('.tabs-stub').attributes('data-active-key')).toBe('mutex')
    expect(routerMocks.replace).toHaveBeenCalledWith({path:'/platform/role-constraints/mutex',query:{}})
    expect(wrapper.text()).not.toContain('新建')
    projected.keys.value = ['mutex', 'mutex-create']
    await flushPromises()
    expect(wrapper.text()).toContain('新建')
    projected.keys.value = []
    await flushPromises()
    expect(wrapper.find('.tabs-stub').exists()).toBe(false)
    wrapper.unmount()
  })

  it('loads hierarchy and role options when platform scope and view permission', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-view'

    mount(PlatformRoleConstraints, {
      global: {
        stubs: createStubs(),
      },
    })
    await flushPromises()
    await flushPromises()

    expect(platformRoleMocks.listPlatformRoleOptions).toHaveBeenCalledWith({ limit: 500 })
    expect(platformConstraintMocks.listPlatformHierarchies).toHaveBeenCalled()
  })

  it('resolves active tab from child route and writes tab changes to path route', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-view'
    routeState.path = '/platform/role-constraints/cardinality'
    routeState.query = {
      activeTenantId: '9',
      keyword: 'rbac',
    }

    const wrapper = mount(PlatformRoleConstraints, {
      global: {
        stubs: createStubs(),
      },
    })
    await flushPromises()
    await wrapper.find('.tab-change').trigger('click')

    expect(wrapper.find('.tabs-stub').attributes('data-active-key')).toBe('cardinality')
    expect(platformConstraintMocks.listPlatformCardinalities).toHaveBeenCalled()
    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/role-constraints/mutex',
      query: {
        keyword: 'rbac',
      },
    })
  })

  it('allows editors with explicit catalog access to load candidates without rule reads', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-edit'

    const wrapper = mount(PlatformRoleConstraints, {
      global: {
        stubs: createStubs(),
      },
    })
    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).not.toContain('平台 RBAC3 需要额外授权')
    expect(platformRoleMocks.listPlatformRoleOptions).toHaveBeenCalledWith({ limit: 500 })
    expect(platformConstraintMocks.listPlatformHierarchies).not.toHaveBeenCalled()
  })

  it('discards violation results from a previous authorization version', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-violation'
    routeState.path = '/platform/role-constraints/violations'
    let complete!: (value: { content: unknown[]; totalElements: number }) => void
    platformConstraintMocks.listPlatformViolations.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
    const wrapper = mount(PlatformRoleConstraints, { global: { stubs: createStubs() } })
    await flushPromises()
    authMocks.version.value = '2'
    await flushPromises()
    complete({ content: [{ id: 123, details: 'stale evidence' }], totalElements: 1 })
    await flushPromises()
    const state = wrapper.vm as unknown as { violations: unknown[]; violationPagination: { total: number } }
    expect(state.violations).toEqual([])
    expect(state.violationPagination.total).toBe(0)
    wrapper.unmount()
  })

  it('allows violation-only readers to open the page and load violations', async () => {
    scopeMocks.isPlatformScope.value = true
    authMocks.token = 't-platform-violation'

    const wrapper = mount(PlatformRoleConstraints, {
      global: {
        stubs: createStubs(),
      },
    })
    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).not.toContain('平台 RBAC3 需要额外授权')
    expect(platformConstraintMocks.listPlatformViolations).toHaveBeenCalled()
    expect(platformConstraintMocks.listPlatformHierarchies).not.toHaveBeenCalled()
    expect(platformRoleMocks.listPlatformRoleOptions).not.toHaveBeenCalled()
    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/role-constraints/violations',
      query: {},
    })
  })
})
