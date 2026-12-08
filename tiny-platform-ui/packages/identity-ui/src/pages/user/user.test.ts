import { mount, shallowMount, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

enableAutoUnmount(afterEach)

const exportMocks = vi.hoisted(() => ({ post: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: { post: exportMocks.post } }))
const apiMocks = vi.hoisted(() => ({
  userList: vi.fn(),
  getUiActionProjection: vi.fn(),
  getUserRoleAssignments: vi.fn(),
  getUserRoleCandidates: vi.fn(),
  changeUserRoles: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
  isAuthenticated: { value: true },
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  userList: apiMocks.userList,
  createUser: vi.fn(),
  updateUser: vi.fn(),
  getUserRoleAssignments: apiMocks.getUserRoleAssignments,
  changeUserRoles: apiMocks.changeUserRoles,
  getUserRoleCandidates: apiMocks.getUserRoleCandidates,
}))

vi.mock('@tiny-platform/access-control-ui/api/navigation', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/access-control-ui/api/navigation')>()
  return {
    ...actual,
    getUiActionProjection: apiMocks.getUiActionProjection,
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

import User from '@tiny-platform/identity-ui/pages/user/user.vue'
import { message, Modal } from 'ant-design-vue'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'

function projection(items: { id?: number; actionKey?: string; [key: string]: unknown }[]) {
  return { actorId: 7, tenantId: 21, policyEpoch: 1, validUntil: new Date(Date.now() + 60000).toISOString(), items }
}

function createSessionPrincipal(permissions: string[], activeScopeType: 'PLATFORM' | 'TENANT' = 'TENANT') {
  return { id: 7, authorities: permissions, activeScopeType, activeTenantId: activeScopeType === 'TENANT' ? 21 : null, activeScopeId: activeScopeType === 'TENANT' ? 21 : null }
}

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

function readExposed<T>(value: T | { value: T }) {
  return value && typeof value === 'object' && 'value' in value ? value.value : value
}

it('discards user rows from the previous tenant after an in-flight request', async () => {
  authMocks.authUser = ref(createSessionPrincipal(['system:user:list'])) as any
  apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
  let resolve!: (value: unknown) => void
  apiMocks.userList.mockImplementationOnce(() => new Promise(done => { resolve = done })).mockResolvedValue({ records: [], total: 0 })
  const wrapper = shallowMount(User)
  await flushPromises(); await flushPromises()
  authMocks.authUser.value = { ...authMocks.authUser.value, activeTenantId: 22, activeScopeId: 22, permissionsVersion: 'new' }
  await flushPromises(); await flushPromises()
  resolve({ records: [{ id: 77, username: 'previous-tenant-secret' }], total: 1 })
  await flushPromises()
  expect(readExposed((wrapper.vm as any).$?.setupState.tableData)).toEqual([])
  wrapper.unmount()
})

describe('user.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    apiMocks.userList.mockResolvedValue({
      records: [{ id: 1, username: 'alice', nickname: 'Alice', enabled: true }],
      total: 1,
    })
    apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
    authMocks.authUser.value = {
      ...createSessionPrincipal(['system:user:list']),
    }
    window.history.replaceState({}, '', '/system/user')
  })

  it('should display user list title and load data on mount', async () => {
    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          UserForm: PassThrough,
          RoleTransfer: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-workspace="tenant-user-management"]').text()).toContain('用户列表')
    expect(wrapper.getComponent({ name: 'TenantUserManagementWorkspace' }).props('nameLabel')).toBe('显示名称')
    expect(apiMocks.userList).toHaveBeenCalled()
    const workspace = wrapper.getComponent({ name: 'TenantUserManagementWorkspace' })
    workspace.props('table').onChange({}, {}, { field: 'userCode', order: 'ascend' })
    await flushPromises()
    expect(apiMocks.userList).toHaveBeenLastCalledWith(expect.objectContaining({ sorterField: 'userCode', sorterOrder: 'ascend' }))
  })

  it('should reload user list when active scope changes', async () => {
    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          UserForm: PassThrough,
          RoleTransfer: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()
    const n = apiMocks.userList.mock.calls.length
    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()
    expect(apiMocks.userList.mock.calls.length).toBeGreaterThan(n)
  })

  it('should not request user list without user management authority', async () => {
    authMocks.authUser.value = {
      ...createSessionPrincipal(['ROLE_USER']),
    }

    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.userList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('用户管理需要额外授权')
  })

  it('should not request user list under platform scope', async () => {
    authMocks.authUser.value = {
      ...createSessionPrincipal(['system:user:list'], 'PLATFORM'),
    }

    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.userList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('当前页面仅支持租户侧作用域')
    expect(wrapper.text()).toContain('/platform/users')
  })

  it('should hide write buttons when runtime ui actions are missing (fail-closed)', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
    authMocks.authUser.value = {
      ...createSessionPrincipal([
        'system:user:list',
        'system:user:create',
        'system:user:edit',
        'system:user:delete',
        'system:user:batch-delete',
        'system:user:batch-enable',
        'system:user:batch-disable',
        'system:user:enable',
        'system:user:disable',
        'system:user:role:assign',
      ]),
    }

    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(apiMocks.getUiActionProjection).toHaveBeenCalledWith('/system/user')
    expect(wrapper.text()).not.toContain('新建')
    expect(wrapper.text()).not.toContain('批量删除')
    expect(wrapper.text()).not.toContain('批量启用')
    expect(wrapper.text()).not.toContain('批量禁用')
  })

  it('uses the independently authorized membership entry and never restores retired global lifecycle buttons', async () => {
    authMocks.authUser = ref(createSessionPrincipal(['system:user:list', 'identity:membership:list'])) as any
    apiMocks.userList.mockResolvedValue({
      records: [
        { id: 1, username: 'alice', nickname: 'Alice', enabled: true },
        { id: 2, username: 'bob', nickname: 'Bob', enabled: false },
      ],
      total: 2,
    })
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { id: 201, name: 'user:batch-enable', title: '批量启用', type: 2, actionKey: 'batch-enable', carrierKind: 'ui_action' },
      { id: 202, name: 'user:batch-disable', title: '批量禁用', type: 2, actionKey: 'batch-disable', carrierKind: 'ui_action' },
      { actionKey: 'memberships' },
    ]))

    const wrapper = mount(User, {
      global: {
        stubs: {
          RouterLink: defineComponent({ props: ['to'], template: '<a :href="to"><slot /></a>' }),
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          UserForm: PassThrough,
          RoleTransfer: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.find('a[href="/tenant/memberships"]').text()).toBe('管理租户成员资格')
    expect(wrapper.text()).not.toContain('批量启用')
    expect(wrapper.text()).not.toContain('批量禁用')
    expect(wrapper.text()).not.toContain('批量删除')

    apiMocks.getUiActionProjection.mockResolvedValue(projection([]))
    authMocks.authUser.value = createSessionPrincipal(['system:user:list'])
    await flushPromises()
    expect(wrapper.find('a[href="/tenant/memberships"]').exists()).toBe(false)
  })


  it('role assignment admission does not implicitly enable profile editing', async () => {
    authMocks.authUser = ref({ id: 7, authorities: ['system:user:list'], activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21 }) as any
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { id: 191, name: 'user:role:assign', title: '用户角色分配', type: 2, actionKey: 'roles', carrierKind: 'ui_action' },
    ]))

    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          UserForm: PassThrough,
          RoleTransfer: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    const state = (wrapper.vm as any).$?.setupState
    expect(readExposed(state.canEditUserManagement)).toBe(false)
    expect(readExposed(state.canAssignUserRoles)).toBe(true)

    state.handleEdit({ id: 1, username: 'alice' })
    await flushPromises()

    expect(readExposed(state.drawerVisible)).toBe(false)
  })

  it('keeps role assignment closed without an exact current tenant scope', async () => {
    authMocks.authUser.value = { ...authMocks.authUser.value, activeScopeId: undefined }
    apiMocks.getUiActionProjection.mockResolvedValue(projection([
      { id: 184, name: 'user:edit', title: '用户编辑', type: 2, actionKey: 'edit', carrierKind: 'ui_action' },
    ]))

    const wrapper = mount(User, {
      global: {
        stubs: {
          'a-table': defineComponent({
            props: ['dataSource'],
            template: '<div class="user-table-stub">rows: {{ (dataSource || []).length }}</div>',
          }),
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-tag': PassThrough,
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-pagination': PassThrough,
          UserForm: PassThrough,
          RoleTransfer: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          EditOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          CloseOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
          StopOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    const state = (wrapper.vm as any).$?.setupState
    expect(readExposed(state.canEditUserManagement)).toBe(false)
    expect(readExposed(state.canAssignUserRoles)).toBe(false)

    await state.openBatchRoleTransfer()
    await flushPromises()

    expect(readExposed(state.showBatchRoleTransfer)).toBe(false)
  })
  it('uses explicit visible assignment deltas and rejects stale context confirmation', async () => {
    apiMocks.getUiActionProjection.mockResolvedValue(projection([{actionKey:'roles'}]))
    authMocks.authUser = ref({ id: 7, authorities: ['system:user:list'], activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21, permissionsVersion: 'a' }) as any
    apiMocks.getUserRoleAssignments.mockResolvedValue([{ assignmentId: 11, roleId: 3, roleName: 'Existing', status: 'ACTIVE' }])
    apiMocks.getUserRoleCandidates.mockResolvedValue([{ roleId: 4, roleName: 'New' }])
    apiMocks.changeUserRoles.mockResolvedValue(undefined)
    const wrapper = shallowMount(User)
    await flushPromises()
    const state = (wrapper.vm as any).$?.setupState
    state.selectedRowKeys = ['12']
    await state.openBatchRoleTransfer()
    await state.handleBatchRoleAssign(['role:4'])
    expect(apiMocks.changeUserRoles).toHaveBeenCalledWith(12, { addRoleIds: [4], removeAssignmentIds: [11] })
    apiMocks.changeUserRoles.mockClear()
    state.selectedRowKeys = ['12']; await state.openBatchRoleTransfer()
    authMocks.authUser.value!.permissionsVersion = 'b'; await nextTick()
    await state.handleBatchRoleAssign(['role:4'])
    expect(apiMocks.changeUserRoles).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})

describe('account credential boundary',()=>{
 it('does not expose a tenant password editor',async()=>{authMocks.authUser=ref(createSessionPrincipal(['system:user:list','system:user:credential:read'])) as any;apiMocks.userList.mockResolvedValue({records:[],total:0});apiMocks.getUiActionProjection.mockResolvedValue(projection([{actionKey:'credential'}]));const wrapper=shallowMount(User);await flushPromises();expect(wrapper.text()).not.toContain('当前租户凭据');expect(wrapper.find('.credential-editor-owned').exists()).toBe(false);expect((wrapper.vm as any).handleCredential).toBeUndefined();});
});

describe('native user export closure',()=>{
 beforeEach(()=>{vi.clearAllMocks();authMocks.authUser=ref({...createSessionPrincipal(['system:user:list']),id:'7',userId:'7',activeScopeId:'21',activeTenantId:'21',permissionsVersion:'pv1'}) as any;apiMocks.userList.mockResolvedValue({records:[],total:0});apiMocks.getUiActionProjection.mockResolvedValue(projection([{actionKey:"export"},{actionKey:"export-async"}]));vi.spyOn(message,'success').mockImplementation(()=>({} as any));vi.spyOn(message,'error').mockImplementation(()=>({} as any));vi.spyOn(Modal,'success').mockImplementation(()=>({} as any));vi.stubGlobal('URL',{createObjectURL:vi.fn(()=> 'blob:owned'),revokeObjectURL:vi.fn()});vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{})})
 afterEach(()=>{vi.unstubAllGlobals()})
 async function view(){const wrapper=shallowMount(User);await flushPromises();await flushPromises();return {wrapper,state:(wrapper.vm as any).$?.setupState}}
 it('exports only visibly selected stable fields and controlled current-page selection',async()=>{const {state}=await view();state.showColumnKeys=['username'];state.query.username='selected';state.pagination.current=3;state.pagination.pageSize=20;exportMocks.post.mockImplementation(async(url:string,body:any)=>url.includes('/prepare/')?({previewId:'12345678-1234-1234-1234-123456789abc',commandId:body.commandId,mode:'SYNC',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60000).toISOString()}):new Blob(['xlsx']));await state.exportUsers('page');const [url,body,config]=exportMocks.post.mock.calls[0];expect(url).toBe('/export/prepare/async');expect(body.delivery).toBe('AUTO');expect(Object.keys(body).sort()).toEqual(['commandId','delivery','expectedActorId','expectedScopeId','expectedScopeType','request']);expect(exportMocks.post.mock.calls[1][1]).toEqual({previewId:'12345678-1234-1234-1234-123456789abc',commandId:body.commandId});expect(body.commandId).toMatch(/^[a-f0-9-]{36}$/);expect(body.request.sheets[0]).toMatchObject({dataset:'user',filters:{username:'selected',__mode:'page',__page:3,__pageSize:20},columns:[{title:expect.any(String),field:'username',children:[],metadata:{}}]});expect(JSON.stringify(body)).not.toMatch(/exportType|nickname|activeTenantId|tenantId|subjectId|async/);expect(config.signal).toBeInstanceOf(AbortSignal);expect(URL.createObjectURL).toHaveBeenCalledOnce()})
 it('all selection uses independent command and binds receipt to stable actor/exactscope',async()=>{const {state}=await view();state.showColumnKeys=['username'];exportMocks.post.mockImplementation(async(url:string,body:any)=>url.includes('/prepare/')?({previewId:'12345678-1234-1234-1234-123456789abc',commandId:body.commandId,mode:'ASYNC',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60000).toISOString()}):({taskId:'12345678-1234-1234-1234-123456789abc',subjectId:'7',scopeType:'TENANT',scopeId:'21'}));await state.exportUsers('all');expect(exportMocks.post.mock.calls[0][1].request.sheets[0].filters.__mode).toBe('all');expect(Modal.success).toHaveBeenCalledOnce()})
 it('scope or permission change aborts pending sync and suppresses late bytes',async()=>{const {state}=await view();state.showColumnKeys=['username'];let resolve!:(x:any)=>void;exportMocks.post.mockImplementation(()=>new Promise(r=>resolve=r));const pending=state.exportUsers('page');const signal=exportMocks.post.mock.calls[0][2].signal;authMocks.authUser.value={...authMocks.authUser.value,permissionsVersion:'pv2'};await nextTick();expect(signal.aborted).toBe(true);resolve(new Blob(['stale']));await pending;expect(URL.createObjectURL).not.toHaveBeenCalled();expect(message.success).not.toHaveBeenCalled()})
 it('foreign receipt never produces a navigation confirmation',async()=>{const {state}=await view();state.showColumnKeys=['username'];exportMocks.post.mockImplementation(async(url:string,body:any)=>url.includes('/prepare/')?({previewId:'12345678-1234-1234-1234-123456789abc',commandId:body.commandId,mode:'ASYNC',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60000).toISOString()}):({taskId:'12345678-1234-1234-1234-123456789abc',subjectId:'8',scopeType:'TENANT',scopeId:'21'}));await state.exportUsers('all');expect(Modal.success).not.toHaveBeenCalled();expect(message.error).toHaveBeenCalledWith(expect.stringContaining('身份或作用域不一致'))})
 it('duplicate clicks share no second pending command',async()=>{const {state,wrapper}=await view();state.showColumnKeys=['username'];exportMocks.post.mockImplementation(()=>new Promise(()=>{}));void state.exportUsers('all');void state.exportUsers('all');expect(exportMocks.post).toHaveBeenCalledOnce();const signal=exportMocks.post.mock.calls[0][2].signal;wrapper.unmount();expect(signal.aborted).toBe(true)})
})
