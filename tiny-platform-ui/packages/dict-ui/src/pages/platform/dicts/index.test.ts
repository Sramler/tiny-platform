import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({
  getPlatformDictTypeList: vi.fn(),
  getPlatformVisibleDictTypes: vi.fn(),
  getPlatformDictOverrides: vi.fn(),
  getPlatformDictOverrideDetails: vi.fn(),
}))

const projection = vi.hoisted(() => ({ hidden: new Set<string>() }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({ visible: (key: string) => !projection.hidden.has(key), loading: { value: false } }),
}))

const routeState = vi.hoisted(() => ({
  path: '/platform/dicts',
  query: {
    activeTenantId: '9',
    targetTenantId: '12',
  } as Record<string, unknown>,
}))

const routerMocks = vi.hoisted(() => ({
  replace: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => reactive(routeState),
  useRouter: () => routerMocks,
}))

vi.mock('@tiny-platform/dict-ui/api/dict', () => ({
  getPlatformDictTypeList: apiMocks.getPlatformDictTypeList,
  getPlatformVisibleDictTypes: apiMocks.getPlatformVisibleDictTypes,
  getPlatformDictOverrides: apiMocks.getPlatformDictOverrides,
  getPlatformDictOverrideDetails: apiMocks.getPlatformDictOverrideDetails,
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: vi.fn(),
    warning: vi.fn(),
  },
}))

const authorityState = vi.hoisted(() => ({ user: null as any }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: authorityState.user }) }))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({ usePlatformScope: () => ({ isPlatformScope: { value: true } }) }))

import PlatformDictPage from '@tiny-platform/dict-ui/pages/platform/dicts/index.vue'

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

const TabsStub = defineComponent({
  props: ['activeKey'],
  emits: ['change'],
  template:
    '<div class="tabs-stub" :data-active-key="activeKey"><button class="tab-change" @click="$emit(\'change\', \'item\')">切换字典项</button><slot /></div>',
})

const dictItemSetDictTypeIdMock = vi.fn()
const DictTypeStub = defineComponent({
  emits: ['view-items'],
  template: '<button class="view-items" @click="$emit(\'view-items\', 10)">查看字典项</button>',
})
const DictItemStub = defineComponent({
  methods: {
    setDictTypeId(dictTypeId: number) {
      dictItemSetDictTypeIdMock(dictTypeId)
    },
  },
  template: '<div>DictItemStub</div>',
})

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('platform/dicts/index.vue', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    projection.hidden.clear()
    authorityState.user = (await import('vue')).ref({ userId: 7, activeScopeType: 'PLATFORM', permissionsVersion: 'one', authorities: ['platform:dict:type:read','platform:dict:item:read','platform:dict:override:summary','platform:dict:override:read'] })
    routeState.path = '/platform/dicts'
    routeState.query = {
      activeTenantId: '9',
      targetTenantId: '12',
    }
    apiMocks.getPlatformDictTypeList.mockResolvedValue({
      content: [{ id: 10, dictCode: 'ENABLE_STATUS', dictName: '启用状态' }],
      totalElements: 1,
      totalPages: 1,
      pageNumber: 0,
      pageSize: 10,
    })
    apiMocks.getPlatformVisibleDictTypes.mockResolvedValue([
      { id: 10, dictCode: 'ENABLE_STATUS', dictName: '启用状态' },
    ])
    apiMocks.getPlatformDictOverrides.mockResolvedValue([
      {
        tenantId: 7,
        tenantCode: 't-7',
        tenantName: '租户7',
        baselineCount: 2,
        overriddenCount: 1,
        inheritedCount: 1,
        orphanOverlayCount: 0,
      },
    ])
    apiMocks.getPlatformDictOverrideDetails.mockResolvedValue([
      {
        value: 'ENABLED',
        status: 'OVERRIDDEN',
        baselineLabel: '启用',
        overlayLabel: '可用',
        effectiveLabel: '可用',
        labelChanged: true,
      },
    ])
  })

  it('loads type options only for the selected overrides resource and then loads summary/detail', async () => {
    routeState.path = '/platform/dicts/overrides'
    const wrapper = mount(PlatformDictPage, {
      global: {
        stubs: {
          DictType: PassThrough,
          DictItem: PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': defineComponent({
            emits: ['click'],
            template: '<button @click="$emit(\'click\', $event)"><slot /></button>',
          }),
          'a-alert': PassThrough,
          'a-table': PassThrough,
          'a-divider': PassThrough,
          'a-tag': PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.getPlatformVisibleDictTypes).toHaveBeenCalledTimes(1)

    await (wrapper.vm as any).loadOverrideSummary()
    await flushPromises()
    expect(apiMocks.getPlatformDictOverrides).toHaveBeenCalledWith(10)

    await (wrapper.vm as any).selectTenant({
      tenantId: 7,
      tenantCode: 't-7',
      tenantName: '租户7',
    })
    await flushPromises()
    expect(apiMocks.getPlatformDictOverrideDetails).toHaveBeenCalledWith(10, 7)
  })

  it('skips dictionary options, summary and detail on a hidden overrides route', async () => {
    projection.hidden.add('overrides')
    routeState.path = '/platform/dicts/overrides'
    const wrapper = mount(PlatformDictPage, {global: {stubs: {DictType: PassThrough, DictItem: PassThrough, 'a-tabs': TabsStub, 'a-tab-pane': PassThrough}}})
    await flushPromises()
    expect(wrapper.find('[tab="租户覆盖关系"]').exists()).toBe(false)
    expect(apiMocks.getPlatformVisibleDictTypes).not.toHaveBeenCalled()
    expect(apiMocks.getPlatformDictOverrides).not.toHaveBeenCalled()
    expect(apiMocks.getPlatformDictOverrideDetails).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('resolves active tab from child route on direct open', async () => {
    routeState.path = '/platform/dicts/overrides'
    routeState.query = {}

    const wrapper = mount(PlatformDictPage, {
      global: {
        stubs: {
          DictType: PassThrough,
          DictItem: PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': PassThrough,
          'a-alert': PassThrough,
          'a-table': PassThrough,
          'a-divider': PassThrough,
          'a-tag': PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.find('.tabs-stub').attributes('data-active-key')).toBe('overrides')
  })

  it('writes tab changes to child route and strips stale tenant query state', async () => {
    const wrapper = mount(PlatformDictPage, {
      global: {
        stubs: {
          DictType: PassThrough,
          DictItem: PassThrough,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': PassThrough,
          'a-alert': PassThrough,
          'a-table': PassThrough,
          'a-divider': PassThrough,
          'a-tag': PassThrough,
        },
      },
    })

    await wrapper.find('.tab-change').trigger('click')

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/dicts/item',
      query: {},
    })
  })

  it('switches to item tab before applying the selected dict type', async () => {
    routerMocks.replace.mockImplementationOnce(async ({path}) => { reactive(routeState).path = path })
    const wrapper = mount(PlatformDictPage, {
      global: {
        stubs: {
          DictType: DictTypeStub,
          DictItem: DictItemStub,
          'a-tabs': TabsStub,
          'a-tab-pane': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': PassThrough,
          'a-alert': PassThrough,
          'a-table': PassThrough,
          'a-divider': PassThrough,
          'a-tag': PassThrough,
        },
      },
    })

    await wrapper.find('.view-items').trigger('click')
    await flushPromises()

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/dicts/item',
      query: {},
    })
    expect(dictItemSetDictTypeIdMock).toHaveBeenCalledWith(10)
  })
  it('does not derive overlay inspection from type catalog read', async () => {
    authorityState.user.value.authorities = ['platform:dict:type:read']
    const wrapper = mount(PlatformDictPage, { global: { stubs: { DictType: PassThrough, DictItem: PassThrough, 'a-tabs': PassThrough, 'a-tab-pane': PassThrough, 'a-form': PassThrough, 'a-form-item': PassThrough, 'a-select': PassThrough, 'a-select-option': PassThrough, 'a-button': PassThrough, 'a-alert': PassThrough, 'a-table': PassThrough, 'a-divider': PassThrough } } })
    await flushPromises()
    await (wrapper.vm as any).loadOverrideSummary()
    await (wrapper.vm as any).selectTenant({ tenantId: 7 })
    expect(apiMocks.getPlatformDictOverrides).not.toHaveBeenCalled()
    expect(apiMocks.getPlatformDictOverrideDetails).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('discards delayed tenant detail after authority withdrawal', async () => {
    routeState.path = '/platform/dicts/overrides'
    let resolveDetail!: (value: unknown[]) => void
    apiMocks.getPlatformDictOverrideDetails.mockReturnValue(new Promise(resolve => { resolveDetail = resolve }))
    const Rows = defineComponent({ props: ['dataSource'], template: '<div class="rows">{{ JSON.stringify(dataSource) }}</div>' })
    const wrapper = mount(PlatformDictPage, { global: { stubs: { DictType: PassThrough, DictItem: PassThrough, 'a-tabs': PassThrough, 'a-tab-pane': PassThrough, 'a-form': PassThrough, 'a-form-item': PassThrough, 'a-select': PassThrough, 'a-select-option': PassThrough, 'a-button': PassThrough, 'a-alert': PassThrough, 'a-table': Rows, 'a-divider': PassThrough } } })
    await flushPromises()
    const pending = (wrapper.vm as any).selectTenant({ tenantId: 7 })
    authorityState.user.value = { ...authorityState.user.value, permissionsVersion: 'two', authorities: [] }
    await nextTick()
    resolveDetail([{ value: 'sensitive-late-row', effectiveLabel: 'late' }])
    await pending
    await nextTick()
    expect(wrapper.text()).not.toContain('sensitive-late-row')
    wrapper.unmount()
  })

})
