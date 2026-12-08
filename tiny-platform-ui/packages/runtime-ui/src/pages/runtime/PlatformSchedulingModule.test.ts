import { mount } from '@vue/test-utils'
import { defineComponent, reactive, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const projection = vi.hoisted(() => ({ hidden: new Set<string>(), loading: false, failed: false, refresh: vi.fn() }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({ visible: (key: string) => !projection.loading && !projection.failed && !projection.hidden.has(key),
    loading: { value: projection.loading }, failed: { get value() { return projection.failed } }, refresh: projection.refresh }),
}))

const routeState = vi.hoisted(() => ({
  path: '/platform/scheduling/chain',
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
  authorities: ['platform:scheduling:chain:list', 'platform:scheduling:task:list'] as string[],
  isPlatformScope: true,
}))

const authState = reactive(authMocks)
const route = reactive(routeState)

vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => routerMocks,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: { get value() { return { activeScopeType: 'PLATFORM', authorities: authState.authorities } } },
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({
    isPlatformScope: {
      __v_isRef: true,
      get value() {
        return authState.isPlatformScope
      },
    },
  }),
}))

vi.mock('@tiny-platform/scheduling-ui/pages/Chain.vue', () => ({
  default: defineComponent({ template: '<div data-test="chain-list">SchedulingChainStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/ChainDetail.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingChainDetailStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/Cluster.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingClusterStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/Task.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingTaskStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/ExecutionLog.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingExecutionLogStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/TaskType.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingTaskTypeStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/ChainHistory.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingChainHistoryStub</div>' }),
}))
vi.mock('@tiny-platform/scheduling-ui/pages/Audit.vue', () => ({
  default: defineComponent({ template: '<div>SchedulingAuditStub</div>' }),
}))

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const TabsStub = defineComponent({
  props: ['activeKey', 'type'],
  emits: ['change'],
  template: '<div><button class="tab-change" @click="$emit(\'change\', \'/platform/scheduling/task\')">切换任务管理</button><slot /></div>',
})

import PlatformSchedulingModule from '@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue'

describe('PlatformSchedulingModule.vue', () => {
  it.each(['scheduling:*', 'scheduling:entry:view', 'scheduling:console:view', 'scheduling:chain:list'])(
    'never derives platform tabs from retired or tenant authority %s', (authority) => {
      authState.authorities = [authority]
      const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
      expect(wrapper.text()).toContain('当前没有可用的调度页签')
      expect(wrapper.text()).not.toContain('SchedulingChainStub')
      wrapper.unmount()
    },
  )

  it('unmounts the chain tab when its independent list projection is revoked', async () => {
    authState.authorities = ['platform:scheduling:chain:list']
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).toContain('SchedulingChainStub')
    authState.authorities = ['platform:scheduling:task:list']
    await nextTick()
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
    expect(wrapper.find('[tab="任务管理"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('does not mount a hidden scheduling tab even when its list action is held', () => {
    projection.hidden.add('scheduling-chain')
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
    expect(wrapper.find('[tab="任务链管理"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('only exposes cluster tab to users with cluster permission', () => {
    authState.isPlatformScope = true
    authState.authorities = ['platform:scheduling:chain:list', 'platform:scheduling:task:list']
    const withoutPermission = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(withoutPermission.find('[tab="集群监控"]').exists()).toBe(false)
    withoutPermission.unmount()
    authState.authorities = ['platform:scheduling:chain:list', 'platform:scheduling:cluster:read']
    const withPermission = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(withPermission.find('[tab="集群监控"]').exists()).toBe(true)
    withPermission.unmount()
  })
  beforeEach(() => {
    vi.clearAllMocks()
    projection.hidden.clear()
    projection.loading = false
    projection.failed = false
    routeState.path = '/platform/scheduling/chain'
    routeState.query = {
      activeTenantId: '9',
      targetTenantId: '12',
    }
    authState.authorities = ['platform:scheduling:chain:list', 'platform:scheduling:task:list']
    authState.isPlatformScope = true
  })

  it('should render platform scheduling business module without the explanatory header', () => {
    const wrapper = mount(PlatformSchedulingModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).not.toContain('Platform Scheduling')
    expect(wrapper.text()).not.toContain('后端数据边界为')
    expect(wrapper.text()).not.toContain('平台运行态说明')
    expect(wrapper.text()).toContain('SchedulingChainStub')
    expect(wrapper.find('[tab="任务链管理"]').exists()).toBe(true)
    expect(wrapper.find('[tab="CHAIN 管理"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('SchedulingTaskTypeStub')
    expect(wrapper.text()).not.toContain('目标租户')
  })

  it('should render tab content from child route on direct open', () => {
    routeState.path = '/platform/scheduling/task-type'
    routeState.query = {}

    const wrapper = mount(PlatformSchedulingModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).toContain('SchedulingTaskStub')
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
  })

  it('should guard missing scheduling permission before loading scheduling module', () => {
    authState.authorities = []

    const wrapper = mount(PlatformSchedulingModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.text()).toContain('当前没有可用的调度页签')
    expect(wrapper.text()).toContain('当前会话没有平台调度列表权限')
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
  })

  it('explains a missing explicit tab selection without bypassing its projection', () => {
    authState.authorities = ['platform:scheduling:chain:list']
    projection.hidden.add('scheduling-chain')
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).toContain('角色导航中是否显式选择了调度页签')
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
    wrapper.unmount()
  })

  it('offers a retry when the projection fails while keeping all tabs hidden', async () => {
    projection.failed = true
    projection.hidden.add('scheduling-chain')
    projection.hidden.add('scheduling-task')
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.get('[role="alert"]').text()).toContain('平台调度管理加载失败')
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
    await wrapper.find('button').trigger('click')
    expect(projection.refresh).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('shows the page-level loading state before the first projection', () => {
    projection.loading = true
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-spin': PassThrough, 'a-tabs': TabsStub } } })
    expect(wrapper.get('[role="status"]').text()).toBe('正在加载平台调度管理…')
    expect(wrapper.findComponent(TabsStub).exists()).toBe(false)
    wrapper.unmount()
  })

  it('selects the first available route on menu entry when chain is hidden', () => {
    routeState.path = '/platform/scheduling'
    projection.hidden.add('scheduling-chain')
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(routerMocks.replace).toHaveBeenCalledWith('/platform/scheduling/task')
    expect(wrapper.find('[tab="任务链管理"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it.each([
    { path: '/platform/scheduling/task', panel: 'logs', authority: 'platform:scheduling:instance:list', target: '/platform/scheduling/logs', selection: { taskId: '28', chainId: '41', instanceId: '72', attempt: '2' } },
    { path: '/platform/scheduling/chain', panel: 'cluster', authority: 'platform:scheduling:cluster:read', target: '/platform/scheduling/cluster', selection: {} },
  ])('upgrades an authorized legacy $panel link while retaining business filters', ({ path, panel, authority, target, selection }) => {
    routeState.path = path
    routeState.query = { panel, activeTenantId: '6', ...selection }
    authState.authorities = [authority]
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(routerMocks.replace).toHaveBeenCalledExactlyOnceWith({ path: target, query: selection })
    expect(wrapper.getComponent(TabsStub).props('activeKey')).toBe(target)
    wrapper.unmount()
  })

  it('keeps the chain list mounted when opening the embedded editor', async () => {
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    const chainList = wrapper.get('[data-test="chain-list"]').element

    route.query = { editor: '1', id: '28' }
    await nextTick()
    expect(wrapper.text()).toContain('SchedulingChainDetailStub')
    expect(wrapper.get('[data-test="chain-list"]').element).toBe(chainList)
    wrapper.unmount()
  })

  it('does not expose cluster telemetry through the old wildcard', () => {
    authState.authorities = ['scheduling:*']
    routeState.query = { panel: 'cluster' }
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.find('[tab="集群监控"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('当前没有可用的调度页签')
    wrapper.unmount()
  })

  it('opens the audit page with its PBAC action alone and hides unrelated tabs', () => {
    authState.authorities = ['platform:scheduling:audit:list']
    routeState.path = '/platform/scheduling/audit'
    routeState.query = {}
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).toContain('SchedulingAuditStub')
    expect(wrapper.find('[tab="任务链管理"]').exists()).toBe(false)
    expect(wrapper.find('[tab="集群监控"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it.each([['scheduling:*'], ['scheduling:audit:list'], ['platform:scheduling:audit:read']])(
    'does not derive platform audit-list access from %s', (authority) => {
      authState.authorities = [authority]
      routeState.path = '/platform/scheduling/audit'
      routeState.query = {}
      const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
      expect(wrapper.text()).not.toContain('SchedulingAuditStub')
      expect(wrapper.text()).toContain('当前没有可用的调度页签')
      wrapper.unmount()
    },
  )

  it('unmounts the audit page immediately when its projection is revoked', async () => {
    authState.authorities = ['platform:scheduling:chain:list', 'platform:scheduling:audit:list']
    routeState.path = '/platform/scheduling/audit'
    routeState.query = {}
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).toContain('SchedulingAuditStub')
    authState.authorities = ['platform:scheduling:chain:list', 'platform:scheduling:task:list']
    await nextTick()
    expect(wrapper.text()).not.toContain('SchedulingAuditStub')
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
    expect(wrapper.find('[tab="任务管理"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('never mounts the platform audit page after switching to tenant scope', async () => {
    authState.authorities = ['platform:scheduling:audit:list']
    routeState.path = '/platform/scheduling/audit'
    routeState.query = {}
    const wrapper = mount(PlatformSchedulingModule, { global: { stubs: { 'a-tabs': TabsStub, 'a-tab-pane': PassThrough } } })
    expect(wrapper.text()).toContain('SchedulingAuditStub')
    authState.isPlatformScope = false
    await nextTick()
    expect(wrapper.text()).not.toContain('SchedulingAuditStub')
    expect(wrapper.text()).toContain('当前页面只支持 PLATFORM 作用域')
    wrapper.unmount()
  })

  it('switches card tabs through browser history without carrying the previous query', async () => {
    const wrapper = mount(PlatformSchedulingModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    expect(wrapper.getComponent(TabsStub).props()).toMatchObject({
      type: 'card', activeKey: '/platform/scheduling/chain',
    })
    await wrapper.get('.tab-change').trigger('click')

    expect(routerMocks.push).toHaveBeenCalledExactlyOnceWith('/platform/scheduling/task')
    expect(routerMocks.replace).not.toHaveBeenCalled()
  })
})
