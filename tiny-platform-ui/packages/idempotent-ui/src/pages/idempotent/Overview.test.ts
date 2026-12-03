import { mount } from '@vue/test-utils'
import { computed, defineComponent, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  getIdempotentMetrics: vi.fn(),
  getIdempotentTopKeys: vi.fn(),
  getIdempotentMqMetrics: vi.fn(),
  tenantList: vi.fn(),
  routerPush: vi.fn(),
  routerReplace: vi.fn(),
  messageError: vi.fn(),
  messageWarning: vi.fn(),
  consoleWarn: vi.fn(),
  routeQuery: {} as Record<string, unknown>,
  authUser: { value: null as Record<string, unknown> | null },
  isPlatformScope: { value: true },
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: mocks.routerPush,
    replace: mocks.routerReplace,
  }),
  useRoute: () => ({
    query: mocks.routeQuery,
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: mocks.authUser,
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
  getIdempotentMqMetrics: mocks.getIdempotentMqMetrics,
}))

vi.mock('@tiny-platform/tenant-ui/api/tenant', () => ({
  tenantList: mocks.tenantList,
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: mocks.messageError,
    warning: mocks.messageWarning,
  },
}))

import Overview from '@tiny-platform/idempotent-ui/pages/idempotent/Overview.vue'

vi.spyOn(console, 'warn').mockImplementation(mocks.consoleWarn)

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

const SelectStub = defineComponent({
  props: {
    value: {
      type: [String, Number],
      default: 'all',
    },
    options: {
      type: Array,
      default: () => [],
    },
  },
  emits: ['change'],
  methods: {
    onChange(event: Event) {
      const value = (event.target as HTMLSelectElement).value
      const option = (this.options as Array<{ value: string | number }>).find(
        (item) => String(item.value) === value,
      )
      this.$emit('change', option?.value ?? value)
    },
  },
  template: `
    <select data-testid="idempotent-tenant-filter" :value="String(value)" @change="onChange">
      <option v-for="option in options" :key="String(option.value)" :value="String(option.value)">
        {{ option.label }}
      </option>
    </select>
  `,
})

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

function createSessionPrincipal(permissions: string[], activeScopeType: 'PLATFORM' | 'TENANT' = 'PLATFORM') {
  return { authorities: permissions, activeScopeType }
}

function mountView() {
  return mount(Overview, {
    global: {
      stubs: {
        'a-space': PassThrough,
        'a-button': ButtonStub,
        'a-row': PassThrough,
        'a-col': PassThrough,
        'a-card': PassThrough,
        'a-statistic': StatisticStub,
        'a-tag': PassThrough,
        'a-progress': PassThrough,
        'a-alert': PassThrough,
        'a-table': PassThrough,
        'a-select': SelectStub,
        ArrowLeftOutlined: PassThrough,
        ReloadOutlined: PassThrough,
      },
    },
  })
}

describe('idempotent Overview.vue', () => {
  beforeEach(() => {
    mocks.authUser = ref<Record<string, unknown> | null>(null)
    mocks.getIdempotentMetrics.mockReset()
    mocks.getIdempotentTopKeys.mockReset()
    mocks.getIdempotentMqMetrics.mockReset()
    mocks.tenantList.mockReset()
    mocks.routerPush.mockReset()
    mocks.routerReplace.mockReset()
    mocks.messageError.mockReset()
    mocks.messageWarning.mockReset()
    mocks.consoleWarn.mockReset()
    mocks.authUser.value = {
      ...createSessionPrincipal(['platform:idempotent:metrics:read','system:tenant:list']),
    }
    mocks.isPlatformScope.value = true
    Object.keys(mocks.routeQuery).forEach((key) => {
      delete mocks.routeQuery[key]
    })

    mocks.routerReplace.mockImplementation(
      async ({ query }: { query?: Record<string, unknown> }) => {
        Object.keys(mocks.routeQuery).forEach((key) => {
          delete mocks.routeQuery[key]
        })
        Object.entries(query ?? {}).forEach(([key, value]) => {
          if (value !== undefined) {
            mocks.routeQuery[key] = value
          }
        })
      },
    )

    mocks.getIdempotentMetrics.mockResolvedValue({
      windowMinutes: 60,
      windowStartEpochMillis: 1741431600000,
      windowEndEpochMillis: 1741435200000,
      passCount: 18,
      hitCount: 3,
      successCount: 15,
      failureCount: 0,
      storeErrorCount: 0,
      validationRejectCount: 1,
      rejectCount: 4,
      totalCheckCount: 22,
      conflictRate: 0.17,
      storageErrorRate: 0,
    })
    mocks.getIdempotentTopKeys.mockResolvedValue([{ key: 'POST /sys/users', count: 6 }])
    mocks.getIdempotentMqMetrics.mockResolvedValue({
      windowMinutes: 60,
      windowStartEpochMillis: 1741431600000,
      windowEndEpochMillis: 1741435200000,
      successCount: 11,
      failureCount: 1,
      duplicateRate: 0.09,
    })
    mocks.tenantList.mockResolvedValue({
      content: [
        { id: 1, code: 'default', name: '平台租户' },
        { id: 7, code: 'demo', name: '演示租户' },
      ],
      totalElements: 2,
    })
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

  it('does not request the tenant directory from metrics permission alone', async () => {
    mocks.authUser.value = createSessionPrincipal(['platform:idempotent:metrics:read'])
    const wrapper = mountView()
    await flushPromises()
    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(1)
    expect(mocks.tenantList).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('should load platform view first and pass activeTenantId after filter changes', async () => {
    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.tenantList).toHaveBeenCalledWith({ page: 0, size: 200 })
    expect(mocks.getIdempotentMetrics).toHaveBeenCalledWith(undefined)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledWith(10, undefined)
    expect(mocks.getIdempotentMqMetrics).toHaveBeenCalledWith(undefined)
    expect(wrapper.text()).toContain('平台汇总')

    await wrapper.get('[data-testid="idempotent-tenant-filter"]').setValue('7')
    await flushPromises()
    await flushPromises()

    expect(mocks.routerReplace).toHaveBeenCalledWith({ query: { activeTenantId: '7' } })
    expect(mocks.getIdempotentMetrics).toHaveBeenLastCalledWith(7)
    expect(mocks.getIdempotentTopKeys).toHaveBeenLastCalledWith(10, 7)
    expect(mocks.getIdempotentMqMetrics).toHaveBeenLastCalledWith(7)
    expect(wrapper.text()).toContain('演示租户 (demo)')
  })

  it('should honor activeTenantId from route query on first load', async () => {
    mocks.routeQuery.activeTenantId = '7'

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.getIdempotentMetrics).toHaveBeenCalledWith(7)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledWith(10, 7)
    expect(mocks.getIdempotentMqMetrics).toHaveBeenCalledWith(7)
    expect(wrapper.text()).toContain('演示租户 (demo)')
  })

  it('should keep overview available when tenant list loading fails', async () => {
    mocks.tenantList.mockRejectedValue(new Error('tenant api down'))

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.getIdempotentMetrics).toHaveBeenCalledTimes(1)
    expect(mocks.getIdempotentTopKeys).toHaveBeenCalledTimes(1)
    expect(mocks.getIdempotentMqMetrics).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('租户列表加载失败')
    expect(mocks.messageError).not.toHaveBeenCalled()
  })

  it('should preserve activeTenantId when returning home', async () => {
    mocks.routeQuery.activeTenantId = '7'

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    await wrapper.findAll('button')[0]?.trigger('click')

    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/',
      query: { activeTenantId: '7' },
    })
  })

  it('should block tenant scoped users before any metrics requests are sent', async () => {
    mocks.isPlatformScope.value = false
    mocks.authUser.value = {
      ...createSessionPrincipal(['platform:idempotent:metrics:read'], 'TENANT'),
    }

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.tenantList).not.toHaveBeenCalled()
    expect(mocks.getIdempotentMetrics).not.toHaveBeenCalled()
    expect(mocks.getIdempotentTopKeys).not.toHaveBeenCalled()
    expect(mocks.getIdempotentMqMetrics).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('平台作用域限制')
  })

  it('should block users without idempotent ops permission before requests are sent', async () => {
    mocks.authUser.value = {
      ...createSessionPrincipal([]),
    }

    const wrapper = mountView()
    await flushPromises()
    await flushPromises()

    expect(mocks.tenantList).not.toHaveBeenCalled()
    expect(mocks.getIdempotentMetrics).not.toHaveBeenCalled()
    expect(mocks.getIdempotentTopKeys).not.toHaveBeenCalled()
    expect(mocks.getIdempotentMqMetrics).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('缺少 `platform:idempotent:metrics:read` 权限')
  })
})
