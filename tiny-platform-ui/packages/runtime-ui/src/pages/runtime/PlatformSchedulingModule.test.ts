import { mount } from '@vue/test-utils'
import { defineComponent, reactive, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const projection = vi.hoisted(() => ({ hidden: new Set<string>() }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({ visible: (key: string) => !projection.hidden.has(key), loading: { value: false } }),
}))

const routeState = vi.hoisted(() => ({
  path: '/platform/scheduling/chain',
  query: {
    activeTenantId: '9',
    targetTenantId: '12',
  } as Record<string, unknown>,
}))

const routerMocks = vi.hoisted(() => ({
  replace: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authorities: ['platform:scheduling:chain:list', 'platform:scheduling:task:list'] as string[],
  isPlatformScope: true,
}))

const authState = reactive(authMocks)

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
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
  default: defineComponent({ template: '<div>SchedulingChainStub</div>' }),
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
  props: ['activeKey'],
  emits: ['change'],
  template: '<div><button class="tab-change" @click="$emit(\'change\', \'taskType\')">切换任务类型</button><slot /></div>',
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
    expect(wrapper.text()).not.toContain('SchedulingChainStub')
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

  it('should strip tenant query when switching platform scheduling tab', async () => {
    const wrapper = mount(PlatformSchedulingModule, {
      global: {
        stubs: {
          'a-alert': PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
        },
      },
    })

    await wrapper.find('.tab-change').trigger('click')

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/scheduling/task',
      query: {},
    })
  })
})
