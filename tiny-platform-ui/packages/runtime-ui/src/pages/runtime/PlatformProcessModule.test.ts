import { mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const projection = vi.hoisted(() => ({ hidden: new Set<string>(), loading: false, failed: false, refresh: vi.fn() }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({
    visible: (key: string) => !projection.loading && !projection.failed && !projection.hidden.has(key),
    loading: { value: projection.loading },
    failed: { value: projection.failed },
    refresh: projection.refresh,
  }),
}))

const routeState = vi.hoisted(() => ({
  path: '/platform/process',
  query: {
    activeTenantId: '9',
    targetTenantId: '12',
  } as Record<string, unknown>,
}))

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authorities: ['workflow:model:read', 'workflow:definition:read', 'workflow:instance:read', 'workflow:task:read'] as string[],
  isPlatformScope: true,
}))

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => routerMocks,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: { get value() { return { activeScopeType: 'PLATFORM', authorities: authMocks.authorities } } },
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({
    isPlatformScope: {
      __v_isRef: true,
      get value() {
        return authMocks.isPlatformScope
      },
    },
  }),
}))

vi.mock('@tiny-platform/workflow-ui/pages/modeling', () => ({
  default: defineComponent({
    props: ['visibleTabs'],
    template: '<div>ProcessModelingStub {{ visibleTabs?.drafts }} {{ visibleTabs?.design }}</div>',
  }),
}))
vi.mock('@tiny-platform/workflow-ui/pages/deployment', () => ({
  default: defineComponent({ template: '<div>ProcessDeploymentStub</div>' }),
}))
vi.mock('@tiny-platform/workflow-ui/pages/definition', () => ({
  default: defineComponent({ template: '<div>ProcessDefinitionStub</div>' }),
}))
vi.mock('@tiny-platform/workflow-ui/pages/instance', () => ({
  default: defineComponent({ template: '<div>ProcessInstanceStub</div>' }),
}))
vi.mock('@tiny-platform/workflow-ui/pages/task', () => ({
  default: defineComponent({ props: ['inbox'], template: '<div>ProcessTaskStub {{ inbox }}</div>' }),
}))

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const TabsStub = defineComponent({
  props: ['activeKey', 'type'],
  emits: ['change'],
  template: '<div><button class="tab-change" @click="$emit(\'change\', \'/platform/process/instance\')">切换实例</button><slot /></div>',
})

import PlatformProcessModule from '@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'

describe('PlatformProcessModule.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    projection.hidden.clear()
    projection.loading = false
    projection.failed = false
    routeState.path = '/platform/process/definition'
    routeState.query = {
      activeTenantId: '9',
      targetTenantId: '12',
    }
    authMocks.authorities = []
    authMocks.isPlatformScope = true
  })

  it('should render platform workflow business module without the explanatory header', () => {
    const wrapper = mount(PlatformProcessModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).not.toContain('Platform Workflow')
    expect(wrapper.text()).not.toContain('平台侧流程管理是 PLATFORM 作用域自己的工作流能力')
    expect(wrapper.text()).not.toContain('平台运行态说明')
    expect(wrapper.text()).toContain('ProcessDefinitionStub')
    expect(wrapper.text()).not.toContain('ProcessInstanceStub')
    expect(wrapper.text()).not.toContain('目标租户')
  })

  it('should render tab content from child route on direct open', () => {
    routeState.path = '/platform/process/instance'
    routeState.query = {}

    const wrapper = mount(PlatformProcessModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).toContain('ProcessInstanceStub')
    expect(wrapper.text()).not.toContain('ProcessDefinitionStub')
  })

  it.each([
    { hidden: [], path: '/platform/process/definition' },
    { hidden: ['process-modeling', 'process-deployment', 'process-definition'], path: '/platform/process/instance' },
  ])('opens the projected default tab from the menu at $path', ({ hidden, path }) => {
    routeState.path = '/platform/process'
    hidden.forEach(key => projection.hidden.add(key))
    const wrapper = mount(PlatformProcessModule, {
      global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } },
    })

    expect(routerMocks.replace).toHaveBeenCalledOnce()
    expect(routerMocks.replace).toHaveBeenCalledWith({ path, query: {} })
    expect(wrapper.text()).not.toContain('当前流程页签不可用')
    wrapper.unmount()
  })

  it('shows deployment records only while the deployment tab is projected', () => {
    routeState.path = '/platform/process/deployment'
    const mountModule = () => mount(PlatformProcessModule, {
      global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } },
    })

    const authorized = mountModule()
    expect(authorized.text()).toContain('ProcessDeploymentStub')
    authorized.unmount()

    projection.hidden.add('process-deployment')
    const denied = mountModule()
    expect(denied.text()).not.toContain('ProcessDeploymentStub')
    expect(denied.text()).toContain('当前流程页签不可用')
    denied.unmount()
  })

  it('opens the personal inbox with only the task tab projected', () => {
    routeState.path = '/platform/process/task'
    for (const key of ['process-definition', 'process-modeling', 'process-deployment', 'process-instance']) {
      projection.hidden.add(key)
    }
    const wrapper = mount(PlatformProcessModule, {
      global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } },
    })
    expect(wrapper.text()).toContain('ProcessTaskStub true')
    expect(wrapper.find('[tab="我的待办"]').exists()).toBe(true)
    expect(wrapper.find('[tab="流程定义"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('passes the projected draft and design tabs to the modeling workspace', () => {
    routeState.path = '/platform/process/modeling'
    const wrapper = mount(PlatformProcessModule, {
      global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } },
    })
    expect(wrapper.text()).toContain('ProcessModelingStub true true')
    expect(wrapper.find('[tab="流程定义"]').exists()).toBe(true)
    expect(wrapper.find('[tab="流程建模"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('does not mount or navigate to a tab omitted from the server projection', async () => {
    routeState.path = '/platform/process/instance'
    projection.hidden.add('process-instance')
    const wrapper = mount(PlatformProcessModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).not.toContain('ProcessInstanceStub')
    expect(wrapper.find('[tab="流程实例"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('当前流程页签不可用')
    await wrapper.get('.tab-change').trigger('click')
    expect(routerMocks.push).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('offers a retry when the projection fails without mounting workflow content', async () => {
    projection.failed = true
    authMocks.authorities = []
    const wrapper = mount(PlatformProcessModule, {
      global: { stubs: { 'a-button': { template: '<button><slot /></button>' } } },
    })
    expect(wrapper.get('[role="alert"]').text()).toContain('平台流程管理加载失败')
    expect(wrapper.text()).not.toContain('ProcessDefinitionStub')
    await wrapper.get('button').trigger('click')
    expect(projection.refresh).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('shows a page loading state while waiting for the initial projection', () => {
    projection.loading = true
    const wrapper = mount(PlatformProcessModule, {
      global: { stubs: { 'a-spin': PassThrough, 'a-tabs': TabsStub } },
    })

    expect(wrapper.get('[role="status"]').text()).toBe('正在加载平台流程管理…')
    expect(wrapper.findComponent(TabsStub).exists()).toBe(false)
    expect(wrapper.text()).not.toContain('ProcessDefinitionStub')
    wrapper.unmount()
  })

  it('should guard non-platform scope before loading workflow module', () => {
    authMocks.isPlatformScope = false

    const wrapper = mount(PlatformProcessModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).toContain('当前页面只支持 PLATFORM 作用域')
    expect(wrapper.text()).not.toContain('ProcessDefinitionStub')
  })

  it('uses route-based card tabs and adds browser history without copying the current query', async () => {
    routeState.path = '/platform/process/modeling'
    routeState.query = { ...routeState.query, tab: 'design', modelId: '10' }
    const wrapper = mount(PlatformProcessModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.getComponent(TabsStub).props()).toMatchObject({
      type: 'card', activeKey: '/platform/process/modeling',
    })
    await wrapper.get('.tab-change').trigger('click')

    expect(routerMocks.push).toHaveBeenCalledWith('/platform/process/instance')
    expect(routerMocks.replace).not.toHaveBeenCalled()
  })
})
