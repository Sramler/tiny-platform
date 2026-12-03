import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, h, computed } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  isPlatformScope: { value: false },
  user: null as any,
  keys: null as any,
}))

vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({useUiActionProjection: () => ({visible:(key: string) => mocks.keys.value.has(key), loading:{value:false}, failed:{value:false}, refresh:vi.fn(), clear:vi.fn()})}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({useAuth: () => ({user:mocks.user})}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({
    isPlatformScope: computed(() => mocks.isPlatformScope.value),
  }),
}))

vi.mock('@tiny-platform/dict-ui/pages/platform/dicts/index.vue', () => ({
  default: defineComponent({
    template: '<div class="platform-dict-page">平台字典管理</div>',
  }),
}))

const TabsStub = defineComponent({
  setup(_, { slots }) {
    return () => h('div', { class: 'tabs' }, slots.default?.())
  },
})

const TabPaneStub = defineComponent({
  props: { tab: { type: String, default: '' } },
  setup(props, { slots }) {
    return () => h('div', { class: 'tab-pane' }, [h('div', props.tab), slots.default?.()])
  },
})

const PassThrough = defineComponent({ template: '<div><slot /></div>' })

import DictIndex from '@tiny-platform/dict-ui/pages/dict/index.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('dict index.vue', () => {
  beforeEach(async () => {
    mocks.keys = (await import('vue')).ref(new Set(['type','item']))
    mocks.user = (await import('vue')).ref({userId:7,activeScopeType:'TENANT',activeTenantId:7,activeScopeId:7,permissionsVersion:'one',authorities:['dict:type:read','dict:item:read']})
    mocks.isPlatformScope.value = false
  })

  it('should render tabs', async () => {
    const wrapper = mount(DictIndex, {
      global: {
        stubs: {
          'a-tabs': TabsStub,
          'a-tab-pane': TabPaneStub,
          DictType: PassThrough,
          DictItem: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('字典类型')
    expect(wrapper.text()).toContain('字典项')
  })

  it('should render platform dict page when current scope is platform', async () => {
    mocks.isPlatformScope.value = true

    const wrapper = mount(DictIndex, {
      global: {
        stubs: {
          'a-tabs': TabsStub,
          'a-tab-pane': TabPaneStub,
          DictType: PassThrough,
          DictItem: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('平台字典管理')
    expect(wrapper.text()).not.toContain('字典类型')
    expect(wrapper.text()).not.toContain('字典项')
  })

  it('item-only authority does not load the type tab', async () => {
    mocks.user.value.authorities = ['dict:item:read']
    const wrapper = mount(DictIndex, {global:{stubs:{'a-tabs':TabsStub,'a-tab-pane':TabPaneStub,DictType:PassThrough,DictItem:PassThrough}}})
    await flushPromises()
    expect(wrapper.text()).toContain('字典项')
    expect(wrapper.text()).not.toContain('字典类型')
    wrapper.unmount()
  })

  it('does not mount tenant tabs when business reads exist but neither presentation was selected', async () => {
    mocks.keys.value = new Set()
    const wrapper = mount(DictIndex, {global:{stubs:{'a-tabs':TabsStub,'a-tab-pane':TabPaneStub,DictType:PassThrough,DictItem:PassThrough}}})
    await flushPromises()
    expect(wrapper.text()).toContain('当前没有可用的字典页签')
    expect(wrapper.find('.tab-pane').exists()).toBe(false)
    wrapper.unmount()
  })

  it('drops a revoked current tab and mounts only the remaining selected tab', async () => {
    const wrapper = mount(DictIndex, {global:{stubs:{'a-tabs':TabsStub,'a-tab-pane':TabPaneStub,DictType:PassThrough,DictItem:PassThrough}}})
    await flushPromises()
    mocks.keys.value = new Set(['item'])
    await flushPromises()
    expect(wrapper.text()).not.toContain('字典类型')
    expect(wrapper.text()).toContain('字典项')
    mocks.user.value.authorities = []
    await flushPromises()
    expect(wrapper.find('.tab-pane').exists()).toBe(false)
    wrapper.unmount()
  })

})
