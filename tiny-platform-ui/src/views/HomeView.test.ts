import { mount, flushPromises as flushAsyncComponents } from '@vue/test-utils'
import { computed, defineComponent, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  getIdempotentMetrics: vi.fn(),
  getIdempotentTopKeys: vi.fn(),
  routerPush: vi.fn(),
  messageError: vi.fn(),
  authUser: { value: null as Record<string, unknown> | null },
  isPlatformScope: { value: true },
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: mocks.routerPush,
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: mocks.authUser,
    isAuthenticated: computed(() => !!mocks.authUser.value),
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({
    isPlatformScope: computed(() => mocks.isPlatformScope.value),
  }),
}))

vi.mock('@tiny-platform/idempotent-ui/api/idempotent', () => ({
  getIdempotentMetrics: mocks.getIdempotentMetrics,
  getIdempotentTopKeys: mocks.getIdempotentTopKeys,
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: mocks.messageError,
  },
}))

vi.mock('@/modules/registry', () => ({
  resolveTinyUiPage: (key: string) => key === 'process/task.vue'
    ? async () => ({ default: defineComponent({ props: ['inbox'], template: '<div>待办组件 {{ inbox }}</div>' }) })
    : undefined,
}))

import HomeView from '@/views/HomeView.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="title" /><slot name="icon" /></div>',
})

const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\', $event)"><slot /><slot name="icon" /></button>',
})

const StatisticStub = defineComponent({
  props: ['title', 'value'],
  template: '<div>{{ title }} {{ value }}</div>',
})

const metricsSnapshot = {
  windowMinutes: 60,
  windowStartEpochMillis: 1741431600000,
  windowEndEpochMillis: 1741435200000,
  passCount: 12,
  hitCount: 2,
  successCount: 10,
  failureCount: 0,
  storeErrorCount: 0,
  validationRejectCount: 0,
  rejectCount: 2,
  totalCheckCount: 14,
  conflictRate: 0.14,
  storageErrorRate: 0,
}

function createSessionPrincipal(authorities: string[]) {
  return { authorities, activeScopeType: 'PLATFORM' }
}

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

function mountView() {
  return mount(HomeView, {
    global: {
      stubs: {
        'a-space': PassThrough,
        'a-button': ButtonStub,
        'a-row': PassThrough,
        'a-col': PassThrough,
        'a-card': PassThrough,
        'a-statistic': StatisticStub,
        'a-tag': PassThrough,
        'a-list': defineComponent({
          props: ['dataSource', 'locale'],
          template: '<div><span v-for="item in dataSource" :key="item.key">{{ item.key }}</span><span v-if="!dataSource.length">{{ locale.emptyText }}</span></div>',
        }),
        'a-list-item': PassThrough,
        ReloadOutlined: PassThrough,
      },
    },
  })
}

describe('HomeView.vue', () => {
  beforeEach(() => {
    mocks.authUser = ref<Record<string, unknown> | null>(null)
    mocks.getIdempotentMetrics.mockReset()
    mocks.getIdempotentTopKeys.mockReset()
    mocks.routerPush.mockReset()
    mocks.messageError.mockReset()
    mocks.authUser.value = null
    mocks.isPlatformScope.value = true
    window.localStorage.clear()
    mocks.getIdempotentMetrics.mockResolvedValue(metricsSnapshot)
    mocks.getIdempotentTopKeys.mockResolvedValue([{ key: 'POST /sys/users', count: 4 }])
  })

  it('shows the personal inbox without a workflow role permission', async () => {
    mocks.authUser.value = { ...createSessionPrincipal([]), userId: '3513' }
    const wrapper = mountView()
    await flushAsyncComponents()
    expect(wrapper.get('[aria-label="我的待办"]').text()).toContain('待办组件 true')
    wrapper.unmount()
  })

  it('ignores metric responses after current permission is revoked', async () => {
    mocks.authUser.value = createSessionPrincipal(['platform:idempotent:metrics:read'])
    let resolve!: (value: any) => void
    mocks.getIdempotentMetrics.mockReturnValueOnce(new Promise(done => { resolve = done }))
    const wrapper = mountView()
    await flushPromises()
    mocks.authUser.value = { ...createSessionPrincipal([]), permissionsVersion: 'revoked' }
    await flushPromises()
    resolve({ passCount: 987654, successCount: 987654, windowMinutes: 60 })
    await flushPromises()
    expect(wrapper.text()).not.toContain('987654')
    expect(mocks.messageError).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('hides the optional metrics card on 403 without a notice or retry loop', async () => {
    mocks.authUser.value = createSessionPrincipal(['platform:idempotent:metrics:read'])
    mocks.getIdempotentMetrics.mockRejectedValueOnce({ response: { status: 403 } })
    const wrapper = mountView()
    await flushPromises()
    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).not.toContain('进入治理页')
    expect(mocks.messageError).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('keeps the workbench usable on summary timeout and retries only the failed summary', async () => {
    mocks.authUser.value = createSessionPrincipal(['platform:idempotent:metrics:read'])
    mocks.getIdempotentMetrics.mockRejectedValueOnce({ code: 'ECONNABORTED' })
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toBe('指标汇总加载超时。')
    expect(wrapper.text()).not.toContain('通过请求')
    expect(wrapper.text()).not.toContain('稳定')
    expect(wrapper.text()).toContain('POST /sys/users')
    await wrapper.get('button').trigger('click')
    expect(mocks.routerPush).toHaveBeenCalledWith('/ops/idempotent')

    let complete!: (snapshot: typeof metricsSnapshot) => void
    mocks.getIdempotentMetrics.mockReturnValueOnce(new Promise(resolve => { complete = resolve }))
    const retry = wrapper.findAll('button').find(button => button.text() === '重试指标汇总')!
    await Promise.all([retry.trigger('click'), retry.trigger('click')])
    expect(wrapper.get('[role="status"]').text()).toBe('正在加载指标汇总…')
    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(2)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledTimes(1)
    complete({ ...metricsSnapshot, passCount: 0, successCount: 0, hitCount: 0, totalCheckCount: 0, rejectCount: 0, conflictRate: 0 })
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('通过请求 0')
    wrapper.unmount()
  })

  it('continues showing the verified summary while only the hotspot list is unavailable', async () => {
    mocks.authUser.value = createSessionPrincipal(['platform:idempotent:metrics:read'])
    mocks.getIdempotentTopKeys.mockRejectedValueOnce({ response: { status: 503 } })
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toBe('热点排行暂时无法加载。')
    expect(wrapper.text()).toContain('通过请求 12')
    expect(wrapper.text()).not.toContain('暂无热点')
    mocks.getIdempotentTopKeys.mockResolvedValueOnce([])
    await wrapper.findAll('button').find(button => button.text() === '重试热点排行')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('暂无热点 scope')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(1)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
  it('should load overview and show governance entry for platform metrics operators', async () => {
    mocks.authUser.value = {
      ...createSessionPrincipal(['platform:idempotent:metrics:read']),
    }

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(1)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledWith(5, undefined, true)
    expect(wrapper.text()).toContain('进入治理页')

    await wrapper.find('button').trigger('click')
    expect(mocks.routerPush).toHaveBeenCalledWith('/ops/idempotent')
  })

  it('should preserve current tenant scope when opening governance page', async () => {
    mocks.authUser.value = {
      ...createSessionPrincipal(['platform:idempotent:metrics:read']),
    }
    window.localStorage.setItem('app_active_tenant_id', '7')

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    await wrapper.find('button').trigger('click')
    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/ops/idempotent',
      query: { activeTenantId: '7' },
    })
  })

  it('should not fetch metrics or show governance entry without authority', async () => {
    mocks.authUser.value = {
      ...createSessionPrincipal([]),
    }

    const wrapper = mountView()
    await flushPromises()

    expect(mocks.getIdempotentMetrics).not.toHaveBeenCalled()
    expect(mocks.getIdempotentTopKeys).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('平台作用域下具备平台级幂等治理权限')
    expect(wrapper.text()).not.toContain('进入治理页')
  })

  it('should not fetch metrics for tenant scoped users even if authority is present', async () => {
    mocks.isPlatformScope.value = false
    mocks.authUser.value = {
      ...createSessionPrincipal(['platform:idempotent:metrics:read']),
    }

    const wrapper = mountView()
    await flushPromises()

    expect(mocks.getIdempotentMetrics).not.toHaveBeenCalled()
    expect(mocks.getIdempotentTopKeys).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('平台作用域下具备平台级幂等治理权限')
    expect(wrapper.text()).not.toContain('进入治理页')
  })
})
