import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const authorityState = vi.hoisted(() => ({ user: null as any, keys: new Set<string>() }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({ useUiActionProjection: () => ({ visible: (key: string) => authorityState.keys.has(key), loading: {value:false}, failed: {value:false}, refresh: vi.fn(), clear: vi.fn() }) }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: authorityState.user }) }))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({ usePlatformScope: () => ({ isPlatformScope: { get value() { return authorityState.user.value.activeScopeType === 'PLATFORM' } } }) }))

const apiMocks = vi.hoisted(() => ({
  getDictItemList: vi.fn(),
  getVisibleDictTypes: vi.fn(),
  getPlatformVisibleDictTypes: vi.fn(),
  getPlatformDictItemList: vi.fn(),
  createPlatformDictItem: vi.fn(),
  updatePlatformDictItem: vi.fn(),
  deletePlatformDictItem: vi.fn(),
}))

const tenantMocks = vi.hoisted(() => ({
  getActiveTenantId: vi.fn(),
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
}))

vi.mock('@tiny-platform/dict-ui/api/dict', () => ({
  getDictItemList: apiMocks.getDictItemList,
  getVisibleDictTypes: apiMocks.getVisibleDictTypes,
  getDictOverlayCandidates: vi.fn(), createDictOverlay: vi.fn(), updateDictOverlay: vi.fn(), deleteDictOverlay: vi.fn(),
  createDictItem: vi.fn(),
  updateDictItem: vi.fn(),
  deleteDictItem: vi.fn(),
  getPlatformVisibleDictTypes: apiMocks.getPlatformVisibleDictTypes,
  getPlatformDictItemList: apiMocks.getPlatformDictItemList,
  createPlatformDictItem: apiMocks.createPlatformDictItem,
  updatePlatformDictItem: apiMocks.updatePlatformDictItem,
  deletePlatformDictItem: apiMocks.deletePlatformDictItem,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  getActiveTenantId: tenantMocks.getActiveTenantId,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('ant-design-vue', () => ({
  message: { error: uiMocks.messageError },
  Modal: { confirm: vi.fn() },
}))

import { Modal } from 'ant-design-vue'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import DictItem from '@tiny-platform/dict-ui/pages/dict/dictItem.vue'

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

const TableStub = defineComponent({
  props: {
    columns: { type: Array, default: () => [] },
    dataSource: { type: Array, default: () => [] },
  },
  setup(props, {slots}) {
    return () =>
      h(
        'div',
        { class: 'dict-item-table' },
        (props.dataSource as { id?: number; value?: string; label?: string }[]).map((r) =>
          h('div', { class: 'dict-item-row', 'data-value': r.value }, [
            h('span', { class: 'item-value' }, String(r.value ?? '')),
            h('span', { class: 'item-label' }, String(r.label ?? '')),
            slots.bodyCell?.({column:{dataIndex:'action'},record:r}),
          ]),
        ),
      )
  },
})

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('dictItem.vue', () => {
  beforeEach(async () => {
    authorityState.keys = new Set(['type','item','dict-type-create','dict-type-update','dict-type-delete','dict-item-create','dict-item-update','dict-item-delete','dict-overlay-create','dict-overlay-delete'])
    vi.clearAllMocks()
    authorityState.user = (await import('vue')).ref({ userId: 7, activeScopeType: 'TENANT', activeTenantId: 7, activeScopeId: 7, permissionsVersion: 'one', authorities: ['dict:type:read','dict:item:read'] })
    tenantMocks.getActiveTenantId.mockReturnValue('7')
    apiMocks.getVisibleDictTypes.mockResolvedValue([
      { id: 10, dictCode: 'STATUS', dictName: '状态' },
    ])
    apiMocks.getDictItemList.mockResolvedValue({
      content: [
        { id: 1, dictTypeId: 10, value: '1', label: '启用' },
        { id: 2, dictTypeId: 10, value: '0', label: '禁用' },
      ],
      totalElements: 2,
      totalPages: 1,
      pageNumber: 0,
      pageSize: 10,
    })
  })

  function mountView(platformMode = false) {
    if (platformMode) authorityState.user.value = { ...authorityState.user.value, activeScopeType: 'PLATFORM', activeTenantId: undefined, activeScopeId: undefined }
    return mount(DictItem, {
      props: { platformMode },
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': defineComponent({
            emits: ['click'],
            template: '<button @click="$emit(\'click\', $event)"><slot /></button>',
          }),
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-drawer': defineComponent({
            props: ['open'],
            template: '<div v-if="open"><slot /></div>',
          }),
          'a-alert': PassThrough,
          'a-pagination': PassThrough,
          'a-textarea': PassThrough,
          'a-input-number': PassThrough,
          'a-switch': PassThrough,
          'a-table': TableStub,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          EyeOutlined: PassThrough,
        },
      },
    })
  }

  it('should load dict items and types on mount and display in table', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.getDictItemList).toHaveBeenCalledTimes(1)
    expect(apiMocks.getVisibleDictTypes).toHaveBeenCalledTimes(1)
    const rows = wrapper.findAll('.dict-item-row')
    expect(rows).toHaveLength(2)
    expect(wrapper.text()).toContain('1')
    expect(wrapper.text()).toContain('0')
    expect(wrapper.text()).toContain('启用')
    expect(wrapper.text()).toContain('禁用')
  })

  it('should show error when tenant is not selected', async () => {
    tenantMocks.getActiveTenantId.mockReturnValue(null)

    mountView()
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('请先确定当前活动租户')
  })

  it('should show error message when load fails', async () => {
    apiMocks.getDictItemList.mockRejectedValue(new Error('load failed'))

    mountView()
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('加载字典项数据失败: load failed')
  })

  it('should display table title', () => {
    const wrapper = mountView()
    expect(wrapper.text()).toContain('字典项管理')
  })

  it('should refetch visible types and items when active scope changes with tenant', async () => {
    const wrapper = mountView()
    await flushPromises()
    const itemCalls = apiMocks.getDictItemList.mock.calls.length
    const typeCalls = apiMocks.getVisibleDictTypes.mock.calls.length
    expect(itemCalls).toBeGreaterThanOrEqual(1)
    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()
    expect(apiMocks.getDictItemList.mock.calls.length).toBeGreaterThan(itemCalls)
    expect(apiMocks.getVisibleDictTypes.mock.calls.length).toBeGreaterThan(typeCalls)
    wrapper.unmount()
  })

  it('should not refetch on active scope change without active tenant', async () => {
    tenantMocks.getActiveTenantId.mockReturnValue(null)
    const wrapper = mountView()
    await flushPromises()
    const itemCalls = apiMocks.getDictItemList.mock.calls.length
    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()
    expect(apiMocks.getDictItemList.mock.calls.length).toBe(itemCalls)
    wrapper.unmount()
  })
  it('platform read does not enable creation or require tenant API fallback', async () => {
    authorityState.user.value.authorities = ['platform:dict:item:read']
    apiMocks.getPlatformVisibleDictTypes.mockResolvedValue([])
    apiMocks.getPlatformDictItemList.mockResolvedValue({ content: [], totalElements: 0 })
    const wrapper = mountView(true)
    await flushPromises()
    expect(apiMocks.getPlatformDictItemList).toHaveBeenCalledTimes(1)
    expect(apiMocks.getDictItemList).not.toHaveBeenCalled()
    ;(wrapper.vm as any).openCreateDrawer()
    await nextTick()
    expect(wrapper.find('.ant-drawer').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('新建')
    wrapper.unmount()
  })
  it('platform delayed list is discarded after permission version withdrawal', async () => {
    authorityState.user.value.authorities = ['platform:dict:item:read']
    apiMocks.getPlatformVisibleDictTypes.mockResolvedValue([])
    let release!: (value: any) => void
    apiMocks.getPlatformDictItemList.mockReturnValue(new Promise(resolve => { release = resolve }))
    const wrapper = mountView(true)
    await nextTick()
    authorityState.user.value = { ...authorityState.user.value, permissionsVersion: 'two', authorities: [] }
    await nextTick()
    release({ content: [{ id: 1, label: 'sensitive-late-row' }], totalElements: 1 })
    await flushPromises()
    expect(wrapper.text()).not.toContain('sensitive-late-row')
    wrapper.unmount()
  })

  it('tenant delayed response is discarded when authority is withdrawn', async () => {
    let release!: (value: any) => void
    apiMocks.getDictItemList.mockReturnValueOnce(new Promise(resolve => { release = resolve }))
    const wrapper = mountView()
    await flushPromises()
    authorityState.user.value = { ...authorityState.user.value, permissionsVersion: 'two', authorities: [] }
    await flushPromises()
    release({content:[{id:9,dictTypeId:10,value:'late',label:'Late'}],totalElements:1})
    await flushPromises()
    expect(wrapper.text()).not.toContain('Late')
    wrapper.unmount()
  })

  it('does not open a write form from business authority alone', async () => {
    authorityState.user.value.authorities = ['platform:dict:item:read','platform:dict:item:create']
    authorityState.keys.clear()
    apiMocks.getPlatformDictItemList.mockResolvedValue({content:[],totalElements:0})
    const wrapper = mountView(true)
    await flushPromises()
    ;(wrapper.vm as any).openCreateDrawer()
    expect((wrapper.vm as any).$ .setupState.drawerVisible).toBe(false)
    expect(apiMocks.createPlatformDictItem).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('rechecks presentation when confirming a previously opened delete', async () => {
    authorityState.user.value.authorities = ['platform:dict:item:read','platform:dict:item:delete']
    apiMocks.getPlatformDictItemList.mockResolvedValue({content:[],totalElements:0})
    const wrapper = mountView(true)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.handleDelete({id:99,dictName:'Test',label:'Test'})
    const confirm = vi.mocked(Modal.confirm).mock.calls.at(-1)?.[0]
    expect(confirm).toBeTruthy()
    authorityState.keys.delete('dict-item-delete')
    await expect((confirm as any).onOk()).rejects.toThrow('授权上下文已变化')
    expect(apiMocks.deletePlatformDictItem).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('keeps a write draft without submitting after its presentation is removed', async () => {
    authorityState.user.value.authorities = ['platform:dict:item:read','platform:dict:item:edit']
    apiMocks.getPlatformDictItemList.mockResolvedValue({content:[],totalElements:0})
    const wrapper = mountView(true)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openEditDrawer({id:99,dictName:'Draft',label:'Draft',dictTypeId:10})
    expect(state.drawerVisible).toBe(true)
    authorityState.keys.delete('dict-item-update')
    await state.handleSubmit()
    expect(state.drawerVisible).toBe(true)
    expect(apiMocks.updatePlatformDictItem).not.toHaveBeenCalled()
    authorityState.user.value = {...authorityState.user.value,permissionsVersion:'revoked',authorities:[]}
    await flushPromises()
    expect(state.drawerVisible).toBe(false)
    await state.handleSubmit()
    expect(apiMocks.updatePlatformDictItem).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not show disabled write icons for protected rows when presentation is absent', async () => {
    authorityState.user.value.authorities = ['dict:item:read','dict:item:edit','dict:item:delete']
    authorityState.keys.clear()
    apiMocks.getDictItemList.mockResolvedValue({content:[{id:99,dictCode:'PROTECTED',dictName:'Protected',label:'Protected',ownerKind:'BASELINE',recordTenantId:0,isBuiltin:true,builtinLocked:true}],totalElements:1})
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('Protected')
    expect(wrapper.text()).not.toContain('编辑')
    expect(wrapper.text()).not.toContain('删除')
    wrapper.unmount()
  })

})
