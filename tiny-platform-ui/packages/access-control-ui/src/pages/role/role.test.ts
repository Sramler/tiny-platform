import { mount, shallowMount, flushPromises as flushVuePromises } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { Modal } from 'ant-design-vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({
  roleList: vi.fn(),
  getRoleForEdit: vi.fn(),
  getRoleMembers: vi.fn(),
  getRoleMemberCandidates: vi.fn(),
  changeRoleMembers: vi.fn(),
  getAllRoles: vi.fn(),
  getRuntimeUiActions: vi.fn(),
  getUiActionProjection: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
  isAuthenticated: { value: true },
}))
vi.mock('@tiny-platform/access-control-ui/api/navigation', () => ({ getUiActionProjection: apiMocks.getUiActionProjection }))

vi.mock('@tiny-platform/access-control-ui/api/role', () => ({
  roleList: apiMocks.roleList,
  getRoleById: vi.fn(),
  getRoleForEdit: apiMocks.getRoleForEdit,
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  getAllRoles: apiMocks.getAllRoles,
  getRoleMembers: apiMocks.getRoleMembers,
  getRoleMemberCandidates: apiMocks.getRoleMemberCandidates,
  changeRoleMembers: apiMocks.changeRoleMembers,
  getRolePermissions: vi.fn(),
  changeRolePermissions: vi.fn(),
  getGrantCondition: vi.fn(),
}))

vi.mock('@tiny-platform/access-control-ui/api/resource', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/access-control-ui/api/resource')>()
  return {
    ...actual,
    getRuntimeUiActions: apiMocks.getRuntimeUiActions,
  }
})

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
    isAuthenticated: authMocks.isAuthenticated,
    login: vi.fn(),
    logout: vi.fn(),
    getAccessToken: vi.fn(),
    fetchWithAuth: vi.fn(),
  }),
  initPromise: Promise.resolve(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => {
  const logger = {
    debug: vi.fn(),
    info: vi.fn(),
    warn: vi.fn(),
    error: vi.fn(),
    log: vi.fn(),
    group: vi.fn(),
    groupEnd: vi.fn(),
    table: vi.fn(),
  }
  return {
    logger,
    persistentLogger: logger,
    default: logger,
  }
})

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

import Role from '@tiny-platform/access-control-ui/pages/role/role.vue'

function createSessionPrincipal(authorities: string[]) {
  return { authorities }
}

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('role.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authMocks.authUser = ref(null)
    apiMocks.roleList.mockResolvedValue({
      content: [
        { id: 1, name: 'Admin', code: 'ROLE_ADMIN', description: '', builtin: true, enabled: true, createdAt: '2026-01-01', updatedAt: '2026-01-01' },
      ],
      totalElements: 1,
    })
    apiMocks.getAllRoles.mockResolvedValue([])
    apiMocks.getRuntimeUiActions.mockResolvedValue([])
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: 21, validUntil: new Date(Date.now()+60000).toISOString(), items: [] })
    authMocks.authUser.value = {
      ...createSessionPrincipal(['system:role:list']),
    }
    window.history.replaceState({}, '', '/system/role')
  })

  it.each([
    { entry: '/system/role', alias: undefined },
    { entry: '/governance/roles', alias: '/governance/roles' },
  ])('opens the authorization editor with buttons granted at $entry and follows current visibility', async ({ entry: path, alias }) => {
    authMocks.authUser.value = { id: 7, activeScopeType: 'PLATFORM', activeTenantId: null, activeScopeId: null }
    const projection = { actorId: 7, tenantId: null, validUntil: new Date(Date.now() + 60000).toISOString() }
    apiMocks.getUiActionProjection.mockResolvedValue({ ...projection, items: [{ actionKey: 'permissions' }] })
    const wrapper = shallowMount(Role, { props: { presentationPagePath: alias }, global: { stubs: {
      'a-table': defineComponent({ props: ['dataSource'], template: '<section><div v-for="record in dataSource" :key="record.id"><slot name="bodyCell" :column="{ dataIndex: \'action\' }" :record="record" /></div></section>' }),
      'a-button': defineComponent({ template: '<button><slot /></button>' }),
      ResourceTransfer: defineComponent({ name: 'ResourceTransfer', props: ['open', 'roleId', 'writable'], template: '<section v-if="open" data-test="authorization-editor" :data-role="roleId" :data-writable="writable" />' }),
    } } })
    await flushVuePromises()
    expect(apiMocks.getUiActionProjection.mock.calls).toEqual([[path]])
    const entry = wrapper.findAll('button').find(button => button.text() === '展示与业务授权')
    expect(entry).toBeDefined()
    await entry!.trigger('click')
    expect(wrapper.get('[data-test="authorization-editor"]').attributes('data-role')).toBe('1')
    expect(wrapper.get('[data-test="authorization-editor"]').attributes('data-writable')).toBe('true')
    apiMocks.getUiActionProjection.mockResolvedValue({ ...projection, items: [] })
    window.dispatchEvent(new Event('focus'))
    await flushVuePromises()
    expect(wrapper.findAll('button').some(button => button.text() === '展示与业务授权')).toBe(false)
    expect(wrapper.get('[data-test="authorization-editor"]').attributes('data-writable')).toBe('false')
    wrapper.unmount()
  })

  it('opens edit with the freshly authorized form when independent view is absent', async () => {
    authMocks.authUser.value = { id: 7, activeScopeType: 'PLATFORM', activeTenantId: null, activeScopeId: null, authorities: ['access:role:list', 'access:role:edit'] }
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: null, validUntil: new Date(Date.now() + 60000).toISOString(), items: [{ actionKey: 'edit' }] })
    const fresh = { name: 'Fresh role name', code: 'ROLE_ADMIN', enabled: true, builtin: true }
    apiMocks.getRoleForEdit.mockRejectedValueOnce(new Error('out of scope')).mockResolvedValue(fresh)
    const wrapper = shallowMount(Role, { global: { stubs: {
      'a-table': defineComponent({
        props: ['dataSource'],
        template: '<section><div v-for="record in dataSource" :key="record.id"><slot name="bodyCell" :column="{ dataIndex: \'action\' }" :record="record" /></div></section>',
      }),
      'a-button': defineComponent({ template: '<button><slot /></button>' }),
      'a-drawer': defineComponent({ template: '<section><slot /></section>' }),
      RoleForm: defineComponent({ name: 'RoleForm', props: ['roleData'], template: '<div>{{ roleData.name }}</div>' }),
    } } })
    await flushVuePromises()
    const edit = wrapper.findAll('button').find(button => button.text() === '编辑')!
    await edit.trigger('click')
    await flushVuePromises()
    expect(wrapper.findComponent({ name: 'RoleForm' }).exists()).toBe(false)
    await edit.trigger('click')
    await flushVuePromises()
    expect(apiMocks.getRoleForEdit).toHaveBeenCalledWith(1)
    expect(wrapper.getComponent({ name: 'RoleForm' }).props('roleData')).toEqual({ ...fresh, id: 1 })
    wrapper.unmount()
  })

  it('closes a tenant role form when the server removes its button projection', async () => {
    authMocks.authUser.value = { id: 7, activeTenantId: 21, activeScopeId: 21, activeScopeType: 'TENANT', permissionsVersion: 'v1' }
    const projection = { actorId: 7, tenantId: 21, validUntil: new Date(Date.now() + 60000).toISOString() }
    apiMocks.getUiActionProjection.mockResolvedValue({ ...projection, items: [{ actionKey: 'create' }] })
    const drawer = defineComponent({ props: ['open'], template: '<section v-if="open" data-test="role-form"><slot /></section>' })
    const wrapper = shallowMount(Role, { global: { stubs: {
      'a-button': defineComponent({ template: '<button><slot /></button>' }),
      'a-drawer': drawer,
    } } })
    await flushVuePromises()
    const create = wrapper.findAll('button').find(button => button.text() === '新建')
    expect(create).toBeDefined()
    await create!.trigger('click')
    expect(wrapper.find('[data-test="role-form"]').exists()).toBe(true)
    apiMocks.getUiActionProjection.mockResolvedValue({ ...projection, items: [] })
    window.dispatchEvent(new Event('focus'))
    await flushVuePromises()
    expect(wrapper.findAll('button').some(button => button.text() === '新建')).toBe(false)
    expect(wrapper.find('[data-test="role-form"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('should display role list title and load data on mount', async () => {
    const wrapper = mount(Role, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="role-table-stub">table rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-pagination': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-transfer': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('角色列表')
    expect(apiMocks.roleList).toHaveBeenCalled()
  })

  it('requests the current PEP even without cached role authorities', async () => {
    authMocks.authUser.value = {
      ...createSessionPrincipal(['ROLE_USER']),
    }

    const wrapper = mount(Role, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="role-table-stub">table rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-pagination': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-transfer': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.roleList).toHaveBeenCalled()
    expect(wrapper.text()).toContain('角色列表')
  })

  it('should hide write buttons when runtime ui actions are missing (fail-closed)', async () => {
    apiMocks.getRuntimeUiActions.mockResolvedValue([])
    authMocks.authUser.value = {
      ...createSessionPrincipal([
        'system:role:list',
        'system:role:create',
        'system:role:edit',
        'system:role:delete',
        'system:role:batch-delete',
        'system:user:role:assign',
        'system:role:permission:assign',
      ]),
    }

    const wrapper = mount(Role, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="role-table-stub">table rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-pagination': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-transfer': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.getRuntimeUiActions).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('新建角色')
    expect(wrapper.text()).not.toContain('批量删除')
    expect(wrapper.text()).not.toContain('编辑')
    expect(wrapper.text()).not.toContain('删除')
  })
  it('reloads for a new permission version and ignores a delayed response from the previous version', async () => {
    const principal = { id: 7, activeScopeType: 'PLATFORM', permissionsVersion: 'v1' }
    authMocks.authUser.value = principal
    let finishFirst!: (value: unknown) => void
    apiMocks.roleList.mockImplementationOnce(() => new Promise(resolve => { finishFirst = resolve }))
      .mockResolvedValueOnce({ content: [{ id: 2, name: 'new version' }], totalElements: 1 })
    const wrapper = shallowMount(Role)
    await flushVuePromises()

    authMocks.authUser.value = { ...principal, displayName: '更新展示名' }
    await flushVuePromises()
    expect(apiMocks.roleList).toHaveBeenCalledTimes(1)

    authMocks.authUser.value = { ...principal, permissionsVersion: 'v2' }
    await flushVuePromises()
    expect(apiMocks.roleList).toHaveBeenCalledTimes(2)
    finishFirst({ content: [{ id: 1, name: 'old version' }], totalElements: 1 })
    await flushVuePromises()
    expect((wrapper.vm as any).tableData).toEqual([{ id: 2, name: 'new version' }])
    wrapper.unmount()
  })

  it('clears rows, selection and actions after a list timeout and restores them on retry', async () => {
    authMocks.authUser.value = { id: 7, activeScopeType: 'PLATFORM', permissionsVersion: 'v1' }
    apiMocks.getUiActionProjection.mockResolvedValue({
      actorId: 7, tenantId: null, validUntil: new Date(Date.now() + 60000).toISOString(), items: [{ actionKey: 'create' }],
    })
    const wrapper = shallowMount(Role, { global: { stubs: {
      'a-button': defineComponent({ template: '<button><slot /></button>' }),
    } } })
    await flushVuePromises()
    const vm = wrapper.vm as any
    expect(vm.canCreateRoleManagement).toBe(true)
    vm.selectedRowKeys = ['1']
    apiMocks.roleList.mockRejectedValueOnce({ code: 'ECONNABORTED' })
    await vm.loadData()
    await flushVuePromises()
    expect(wrapper.get('[role="alert"]').text()).toBe('角色列表加载超时，请重试。')
    expect(vm.tableData).toEqual([])
    expect(vm.selectedRowKeys).toEqual([])
    expect(vm.canCreateRoleManagement).toBe(false)

    await wrapper.get('button').trigger('click')
    await flushVuePromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(vm.tableData[0].id).toBe(1)
    expect(vm.canCreateRoleManagement).toBe(true)
    expect(apiMocks.roleList).toHaveBeenCalledTimes(3)
    wrapper.unmount()
  })

  it('discards an old-scope response after current authorization is rejected', async () => {
    let resolveOld!: (value: unknown) => void
    apiMocks.roleList.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
      .mockRejectedValueOnce({ response: { status: 403 } })
    const wrapper = mount(Role, { global: { stubs: { RoleForm: true, UserTransfer: true, ResourceTransfer: true, VueDraggable: true } } })
    await flushPromises()
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 22, activeScopeId: 22, permissionsVersion: 'new' }
    await flushPromises()
    resolveOld({ content: [{ id: 99, name: 'old-scope-secret' }], totalElements: 1 })
    await flushPromises()
    expect(apiMocks.roleList).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[role="alert"]').text()).toBe('当前作用域未授权读取角色列表。')
    expect(wrapper.text()).not.toContain('old-scope-secret')
    wrapper.unmount()
  })

  it('sends only explicit member changes and preserves unobserved assignments', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: 21, validUntil: new Date(Date.now()+60000).toISOString(), items: [{ actionKey: 'members' }] })
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21 }
    apiMocks.getRoleMembers.mockResolvedValue([{ assignmentId: 91, userId: 10, username: 'visible', status: 'ACTIVE', startsAt: '2026-01-01', endsAt: null }])
    apiMocks.getRoleMemberCandidates.mockResolvedValue([{ userId: 12, username: 'candidate' }])
    apiMocks.changeRoleMembers.mockResolvedValue(undefined)
    const wrapper = mount(Role, { global: { stubs: { RoleForm: true, UserTransfer: true, ResourceTransfer: true, VueDraggable: true } } })
    await flushPromises()
    const vm = wrapper.vm as any
    vm.selectedRowKeys = ['2']
    await vm.openBatchUserTransfer()
    await vm.handleBatchUserAssign(['user:12'])
    expect(apiMocks.changeRoleMembers).toHaveBeenCalledWith(2, { addUserIds: [12], removeAssignmentIds: [91] })
    wrapper.unmount()
  })
  it('retains member additions and exact revocations after step-up without replaying them', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: 21, validUntil: new Date(Date.now()+60000).toISOString(), items: [{ actionKey: 'members' }] })
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21 }
    apiMocks.getRoleMembers.mockResolvedValue([{ assignmentId: 91, userId: 10, username: 'visible', status: 'ACTIVE', startsAt: '2026-01-01', endsAt: null }])
    apiMocks.getRoleMemberCandidates.mockResolvedValue([{ userId: 12, username: 'candidate' }])
    apiMocks.changeRoleMembers.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'access:role:members:change'}}}).mockResolvedValueOnce(undefined)
    const wrapper = mount(Role, { global: { stubs: { RoleForm:true, UserTransfer:true, ResourceTransfer:true, VueDraggable:true } } })
    await flushPromises()
    const vm = wrapper.vm as any
    vm.selectedRowKeys = ['2']; await vm.openBatchUserTransfer()
    vm.batchSelectedUserIds = ['user:12']; await nextTick()
    await vm.handleBatchUserAssign(['user:12'])
    expect(vm.showBatchUserTransfer).toBe(true)
    expect(vm.batchSelectedUserIds).toEqual(['user:12'])
    expect(apiMocks.changeRoleMembers).toHaveBeenCalledTimes(1)
    window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed')); await flushVuePromises()
    expect(apiMocks.changeRoleMembers).toHaveBeenCalledTimes(1)
    await vm.handleBatchUserAssign(['user:12'])
    expect(apiMocks.changeRoleMembers).toHaveBeenCalledTimes(2)
    expect(apiMocks.changeRoleMembers.mock.calls[1]).toEqual(apiMocks.changeRoleMembers.mock.calls[0])
    expect(vm.showBatchUserTransfer).toBe(false)
    wrapper.unmount()
  })
  it('keeps member selection after effect review and requires manual resubmit', async () => {
    const confirm = vi.spyOn(Modal, 'confirm').mockReturnValue({ destroy: vi.fn(), update: vi.fn() })
    const digest = 'd'.repeat(64)
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: 21, validUntil: new Date(Date.now()+60000).toISOString(), items: [{ actionKey: 'members' }] })
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21 }
    apiMocks.getRoleMembers.mockResolvedValue([])
    apiMocks.getRoleMemberCandidates.mockResolvedValue([{ userId: 12, username: 'candidate' }])
    apiMocks.changeRoleMembers.mockRejectedValueOnce({ response: { status: 409, data: { roleAssignmentReview: {
      digest, canConfirm: true, entries: [{ targetUserId: 12, roleId: 2, sourceId: 8, action: 'user:read', resourceType: 'user', status: 'CONDITIONAL' }],
    } } } }).mockResolvedValueOnce(undefined)
    const wrapper = mount(Role, { global: { stubs: { RoleForm: true, UserTransfer: true, ResourceTransfer: true, VueDraggable: true } } })
    await flushPromises()
    const vm = wrapper.vm as any
    vm.selectedRowKeys = ['2']; await vm.openBatchUserTransfer()
    vm.batchSelectedUserIds = ['user:12']; await nextTick()
    await vm.handleBatchUserAssign(['user:12'])
    expect(vm.showBatchUserTransfer).toBe(true)
    expect(vm.batchSelectedUserIds).toEqual(['user:12'])
    await (confirm.mock.calls[0]![0] as any).onOk()
    expect(apiMocks.changeRoleMembers).toHaveBeenCalledTimes(1)
    await vm.handleBatchUserAssign(['user:12'])
    expect(apiMocks.changeRoleMembers).toHaveBeenLastCalledWith(2, { addUserIds: [12], removeAssignmentIds: [], activationReviewDigest: digest })
    wrapper.unmount(); confirm.mockRestore()
  })
  it('allows grant candidates without member-read authority and rejects an old-scope confirmation', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue({ actorId: 7, tenantId: 21, validUntil: new Date(Date.now()+60000).toISOString(), items: [{ actionKey: 'members' }] })
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21 }
    apiMocks.getRoleMembers.mockRejectedValue(new Error('read denied'))
    apiMocks.getRoleMemberCandidates.mockResolvedValue([{ userId: 12, username: 'candidate' }])
    const wrapper = mount(Role, { global: { stubs: { RoleForm: true, UserTransfer: true, ResourceTransfer: true, VueDraggable: true } } })
    await flushPromises()
    const vm = wrapper.vm as any
    vm.selectedRowKeys = ['2']
    await vm.openBatchUserTransfer()
    expect(vm.showBatchUserTransfer).toBe(true)
    expect(vm.memberBaseline).toEqual([])
    authMocks.authUser.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 22, activeScopeId: 22 }
    await vm.handleBatchUserAssign(['user:12'])
    expect(apiMocks.changeRoleMembers).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
