import { mount, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
enableAutoUnmount(afterEach)

const apiMocks = vi.hoisted(() => ({
  tenantList: vi.fn(),
  getTenantForEdit: vi.fn(),
  getTenantById: vi.fn(),
  updateTenant: vi.fn(),
  deleteTenant: vi.fn(),
  deleteTenants: vi.fn(),
  initializePlatformTemplate: vi.fn(),
  freezeTenant: vi.fn(),
  unfreezeTenant: vi.fn(),
  decommissionTenant: vi.fn(),
  getUiActionProjection: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  path: '/system/tenant',
}))

const antMocks = vi.hoisted(() => ({
  message: {
    success: vi.fn(),
    warning: vi.fn(),
    error: vi.fn(),
  },
  modalConfirm: vi.fn(),
}))

const wizardMocks = vi.hoisted(() => ({
  mountSequence: 0,
}))

vi.mock('ant-design-vue', () => ({
  message: antMocks.message,
  Modal: {
    confirm: antMocks.modalConfirm,
  },
}))

vi.mock('@tiny-platform/tenant-ui/api/tenant', () => ({
  tenantList: apiMocks.tenantList,
  getTenantById: apiMocks.getTenantById,
  getTenantForEdit: apiMocks.getTenantForEdit,
  updateTenant: apiMocks.updateTenant,
  deleteTenant: apiMocks.deleteTenant,
  deleteTenants: apiMocks.deleteTenants,
  initializePlatformTemplate: apiMocks.initializePlatformTemplate,
  freezeTenant: apiMocks.freezeTenant,
  unfreezeTenant: apiMocks.unfreezeTenant,
  decommissionTenant: apiMocks.decommissionTenant,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
    isAuthenticated: { value: true },
    login: vi.fn(),
    logout: vi.fn(),
    getAccessToken: vi.fn(),
    fetchWithAuth: vi.fn(),
  }),
}))

vi.mock('@tiny-platform/access-control-ui/api/navigation', () => ({
  getUiActionProjection: apiMocks.getUiActionProjection,
}))

vi.mock('@tiny-platform/tenant-ui/pages/tenant/TenantCreateWizard.vue', () => ({
  default: defineComponent({
    emits: ['cancel', 'completed'],
    setup() {
      const instanceId = ++wizardMocks.mountSequence
      return { instanceId }
    },
    template: `
      <div data-test="tenant-create-wizard">
        <span data-test="wizard-instance">{{ instanceId }}</span>
        <button
          data-test="wizard-completed"
          @click="$emit('completed')"
        >
          wizard-completed
        </button>
        <button data-test="wizard-cancel" @click="$emit('cancel')">wizard-cancel</button>
      </div>
    `,
  }),
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ path: routerMocks.path }),
  useRouter: () => ({ push: routerMocks.push }),
}))

const FormStub = defineComponent({ setup(_, { expose }) { expose({ validate: () => Promise.resolve() }); return {} }, template: '<div><slot /></div>' })
const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const ButtonStub = defineComponent({
  props: { disabled: Boolean },
  emits: ['click'],
  template: '<button :disabled="disabled" @click="$emit(\'click\', $event)"><slot /></button>',
})
const DrawerStub = defineComponent({
  props: {
    open: {
      type: Boolean,
      default: false,
    },
    closable: {
      type: Boolean,
      default: true,
    },
    maskClosable: {
      type: Boolean,
      default: true,
    },
    keyboard: {
      type: Boolean,
      default: true,
    },
  },
  template: '<div v-if="open"><slot /></div>',
})

function projection(items: { id?: number; actionKey?: string; [key: string]: unknown }[]) {
  return { actorId: 7, tenantId: null, policyEpoch: 1, validUntil: new Date(Date.now() + 60000).toISOString(), items }
}

function createSessionPrincipal(authorities: string[], activeScopeType: 'PLATFORM' | 'TENANT' = 'PLATFORM') {
  return { id: 7, authorities, activeScopeType, activeTenantId: activeScopeType === 'TENANT' ? 21 : null, activeScopeId: activeScopeType === 'TENANT' ? 21 : null }
}

import Tenant from '@tiny-platform/tenant-ui/pages/tenant/Tenant.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

describe('Tenant.vue', () => {
  function mountTenant() {
    return mount(Tenant, {
      global: {
        stubs: {
          'a-form': FormStub,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-input-password': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-table': defineComponent({ name: 'TenantTableStub', props: ['dataSource'], template: '<div class="table"><div v-for="record in dataSource" :key="record.id"><slot name="bodyCell" :record="record" :column="{ dataIndex: \'action\' }" /></div></div>' }),
          'a-tag': PassThrough,
          'a-pagination': PassThrough,
          'a-drawer': DrawerStub,
          'a-input-number': PassThrough,
          'a-switch': PassThrough,
          'a-textarea': PassThrough,
          'a-steps': PassThrough,
          'a-step': PassThrough,
          'a-alert': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
        },
      },
    })
  }

  async function openCreateWizard(wrapper: ReturnType<typeof mountTenant>) {
    const createButton = wrapper.findAll('button').find((node) => node.text().includes('新建'))
    expect(createButton).toBeTruthy()
    await createButton!.trigger('click')
    await flushPromises()
  }

  beforeEach(() => {
    vi.clearAllMocks()
    wizardMocks.mountSequence = 0
    routerMocks.path = '/system/tenant'
    apiMocks.tenantList.mockResolvedValue({ content: [], totalElements: 0 })
    apiMocks.getTenantForEdit.mockImplementation(async (id: number) => ({ id, profileRevision: '3', code: 't1', name: 'Tenant 1', lifecycleStatus: 'ACTIVE' }))
    apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
    authMocks.authUser.value = {
      ...createSessionPrincipal(['platform:tenant:list', 'platform:tenant:view'], 'PLATFORM'),
    }
    window.history.replaceState({}, '', '/system/tenant')
  })

  it('discards an old list response after leaving platform scope', async () => {
    authMocks.authUser = reactive({ value: createSessionPrincipal(['platform:tenant:list'], 'PLATFORM') as Record<string, unknown> | null })
    let resolveList!: (value: any) => void
    apiMocks.tenantList.mockReturnValue(new Promise(resolve => { resolveList = resolve }))
    const wrapper = mountTenant()
    await flushPromises()
    expect(apiMocks.tenantList).toHaveBeenCalled()
    authMocks.authUser.value = createSessionPrincipal([], 'TENANT')
    await flushPromises()
    resolveList({ content: [{ id: 1, code: 'stale-tenant', name: 'stale-tenant' }], totalElements: 1 })
    await flushPromises()
    expect(wrapper.text()).not.toContain('stale-tenant')
    expect(wrapper.find('.table').exists()).toBe(false)
  })

  it('should render title and call tenantList on mount', async () => {
    const wrapper = mountTenant()
    await flushPromises()

    expect(wrapper.text()).toContain('租户列表')
    expect(apiMocks.tenantList).toHaveBeenCalled()
  })

  it('should not request tenant list for non-platform tenant users', async () => {
    authMocks.authUser.value = {
      ...createSessionPrincipal(['platform:tenant:list'], 'TENANT'),
    }

    const wrapper = mountTenant()
    await flushPromises()

    expect(apiMocks.tenantList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('租户管理仅对平台管理员开放')
  })

  it('should hide write buttons when runtime ui actions are missing (fail-closed)', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
    authMocks.authUser.value = {
      ...createSessionPrincipal([
        'platform:tenant:list',
        'platform:tenant:view',
        'system:tenant:create',
        'platform:tenant:profile:edit',
        'platform:tenant:delete',
        'system:tenant:template:initialize',
        'platform:tenant:freeze',
        'platform:tenant:unfreeze',
        'platform:tenant:decommission',
      ], 'PLATFORM'),
    }

    const wrapper = mountTenant()
    await flushPromises()

    expect(apiMocks.getUiActionProjection).toHaveBeenCalledWith('/system/tenant')
    expect(wrapper.text()).not.toContain('新建租户')
    expect(wrapper.text()).not.toContain('批量删除')
  })

  it('should render create button when runtime ui actions include tenant create', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'create' },
    ]))

    const wrapper = mountTenant()
    await flushPromises()

    expect(apiMocks.getUiActionProjection).toHaveBeenCalledWith('/system/tenant')
    expect(wrapper.text()).toContain('新建')
  })

  it('should resolve runtime actions on platform route with system tenant menu path alias', async () => {
    routerMocks.path = '/platform/tenants'
    window.history.replaceState({}, '', '/platform/tenants')

    const wrapper = mountTenant()
    await flushPromises()

    expect(apiMocks.getUiActionProjection).toHaveBeenCalledWith('/system/tenant')
  })

  it('should open tenant create wizard when clicking create', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'create' },
    ]))
    const wrapper = mountTenant()
    await flushPromises()

    await openCreateWizard(wrapper)

    expect(wrapper.find('[data-test="tenant-create-wizard"]').exists()).toBe(true)
  })

  it('should disable drawer built-in close controls for create wizard', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'create' },
    ]))
    const wrapper = mountTenant()
    await flushPromises()

    await openCreateWizard(wrapper)

    const createDrawer = wrapper.findAllComponents(DrawerStub)[0]
    expect(createDrawer?.props('closable')).toBe(false)
    expect(createDrawer?.props('maskClosable')).toBe(false)
    expect(createDrawer?.props('keyboard')).toBe(false)
  })

  it('should refresh list after approval submission and keep the result drawer open', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'create' },
    ]))
    const wrapper = mountTenant()
    await flushPromises()

    await openCreateWizard(wrapper)
    expect(wrapper.find('[data-test="tenant-create-wizard"]').exists()).toBe(true)
    await wrapper.find('[data-test="wizard-completed"]').trigger('click')
    await flushPromises()

    expect(apiMocks.tenantList).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-test="tenant-create-wizard"]').exists()).toBe(true)
  })

  it('should remount wizard with a fresh instance after close and reopen', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'create' },
    ]))
    const wrapper = mountTenant()
    await flushPromises()

    await openCreateWizard(wrapper)
    const firstInstanceId = wrapper.find('[data-test="wizard-instance"]').text()

    await wrapper.find('[data-test="wizard-cancel"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="tenant-create-wizard"]').exists()).toBe(false)

    await openCreateWizard(wrapper)
    const secondInstanceId = wrapper.find('[data-test="wizard-instance"]').text()

    expect(secondInstanceId).not.toBe(firstInstanceId)
  })

  it('should keep edit flow in TenantForm without opening wizard', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { actionKey: 'tenant-edit' },
    ]))
    apiMocks.tenantList.mockResolvedValue({
      content: [{ id: 1, code: 't1', name: 'Tenant 1', lifecycleStatus: 'ACTIVE' }],
      totalElements: 1,
    })

    const wrapper = mountTenant()
    await flushPromises()

    await wrapper.findAll('button').find(node => node.text().trim() === '编辑')!.trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="tenant-create-wizard"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('取消')
    expect(wrapper.text()).toContain('保存')
  })
  it('uses current edit-read fields and revision instead of the list snapshot without independent view', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-edit' }]))
    apiMocks.tenantList.mockResolvedValue({ content: [{ id: 21, profileRevision: '1', code: 'stale', name: 'Old list', lifecycleStatus: 'ACTIVE' }], totalElements: 1 })
    const wrapper = mountTenant()
    await flushPromises()
    await wrapper.findAll('button').find(node => node.text().trim() === '编辑')!.trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find(node => node.text().trim() === '保存')!.trigger('click')
    await flushPromises()
    expect(apiMocks.getTenantForEdit).toHaveBeenCalledWith(21)
    expect(apiMocks.getTenantById).not.toHaveBeenCalled()
    expect(apiMocks.updateTenant).toHaveBeenCalledWith(21, '3', expect.objectContaining({ code: 't1', name: 'Tenant 1' }))
    expect(apiMocks.updateTenant.mock.calls[0]?.[2]).not.toHaveProperty('id')
    expect(apiMocks.updateTenant.mock.calls[0]?.[2]).not.toHaveProperty('lifecycleStatus')
  })

  it('does not open a form after edit-read is denied or use the list as fallback', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-edit' }]))
    apiMocks.tenantList.mockResolvedValue({ content: [{ id: 21, profileRevision: '1', code: 'old', name: 'Old list' }], totalElements: 1 })
    apiMocks.getTenantForEdit.mockRejectedValueOnce({ response: { status: 403 } })
    const wrapper = mountTenant(); await flushPromises()
    await wrapper.findAll('button').find(node => node.text().trim() === '编辑')!.trigger('click'); await flushPromises()
    expect(wrapper.findAll('button').some(node => node.text().trim() === '保存')).toBe(false)
    expect(apiMocks.updateTenant).not.toHaveBeenCalled()
    expect(apiMocks.getTenantById).not.toHaveBeenCalled()
  })
  it('discards an edit-read response after the authorization context changes', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-edit' }]))
    apiMocks.tenantList.mockResolvedValue({ content: [{ id: 21, profileRevision: '1', code: 'old', name: 'Old list' }], totalElements: 1 })
    let resolve!: (value: any) => void
    apiMocks.getTenantForEdit.mockReturnValueOnce(new Promise(done => { resolve = done }))
    const wrapper = mountTenant(); await flushPromises()
    await wrapper.findAll('button').find(node => node.text().trim() === '编辑')!.trigger('click'); await flushPromises()
    authMocks.authUser.value = { ...createSessionPrincipal(['platform:tenant:list'], 'PLATFORM'), permissionsVersion: 'changed' }
    await nextTick()
    resolve({ id: 21, profileRevision: '3', code: 'current', name: 'Current' }); await flushPromises()
    expect(wrapper.findAll('button').some(node => node.text().trim() === '保存')).toBe(false)
    expect(apiMocks.updateTenant).not.toHaveBeenCalled()
  })

  it('rejects an edit opened under an earlier authorization context', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-edit' }]))
    apiMocks.tenantList.mockResolvedValue({ content: [{ id: 21, profileRevision: '0', code: 't1', name: 'Tenant 1', lifecycleStatus: 'ACTIVE' }], totalElements: 1 })
    const wrapper = mountTenant()
    await flushPromises()
    await wrapper.findAll('button').find(node => node.text().trim() === '编辑')!.trigger('click')
    await flushPromises()
    authMocks.authUser.value = { ...createSessionPrincipal(['platform:tenant:list'], 'PLATFORM'), permissionsVersion: 'changed' }
    await nextTick()
    const save = wrapper.findAll('button').find(node => node.text().trim() === '保存')
    if (save) await save.trigger('click')
    await flushPromises()
    expect(apiMocks.updateTenant).not.toHaveBeenCalled()
  })

  it('rejects lifecycle confirmation after the authorization context changes', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-freeze' }]))
    const wrapper = mountTenant()
    await flushPromises()
    const vm = wrapper.vm as unknown as { throttledFreeze: (record: unknown) => void }
    vm.throttledFreeze({ id: 21, name: 'Target', lifecycleStatus: 'ACTIVE' })
    const confirmation = antMocks.modalConfirm.mock.calls.at(-1)?.[0]
    expect(confirmation).toBeDefined()
    authMocks.authUser.value = createSessionPrincipal([], 'TENANT')
    await nextTick()
    await expect(confirmation.onOk()).rejects.toThrow('授权上下文已变化')
    expect(apiMocks.freezeTenant).not.toHaveBeenCalled()
  })

  it('submits batch deletion as one atomic command', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-delete' }]))
    apiMocks.deleteTenants.mockResolvedValue(undefined)
    const wrapper = mountTenant()
    await flushPromises()
    const vm = wrapper.vm as unknown as { selectedRowKeys: number[]; throttledBatchDelete: () => void }
    vm.selectedRowKeys = [21, 22]
    vm.throttledBatchDelete()
    await antMocks.modalConfirm.mock.calls.at(-1)?.[0].onOk()
    expect(apiMocks.deleteTenants).toHaveBeenCalledExactlyOnceWith([21, 22])
    expect(apiMocks.deleteTenant).not.toHaveBeenCalled()
  })

  it('offers reauthentication without submitting or replaying a lifecycle command', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{ actionKey: 'tenant-freeze' }]))
    const wrapper = mountTenant()
    await flushPromises()
    await wrapper.get('[data-test="tenant-lifecycle-step-up"]').trigger('click')
    expect(routerMocks.push).toHaveBeenCalledWith({ path: '/self/security/totp-verify', query: { redirect: routerMocks.path } })
    expect(apiMocks.freezeTenant).not.toHaveBeenCalled()
    expect(antMocks.modalConfirm).not.toHaveBeenCalled()
  })

})
