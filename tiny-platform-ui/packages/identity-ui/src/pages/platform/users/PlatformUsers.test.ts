import { enableAutoUnmount, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick, reactive, toRef, type Ref } from 'vue'
import { takePlatformUserGrantIntent } from '@tiny-platform/access-control-ui/composables/platformUserGrantIntent'
import PlatformUserGovernanceTab from '@tiny-platform/identity-ui/pages/platform/users/components/PlatformUserGovernanceTab.vue'
import PlatformTenantStewardshipTab from '@tiny-platform/identity-ui/pages/platform/users/components/PlatformTenantStewardshipTab.vue'
import TenantMemberCommandDialog from '../../user/TenantMemberCommandDialog.vue'
import PlatformUsers from '@tiny-platform/identity-ui/pages/platform/users/PlatformUsers.vue'

enableAutoUnmount(afterEach)
const runtimeState = reactive({ userId: 99 as number | string | undefined, permissionsVersion: 1, activeTenantId: undefined as number | undefined })

const platformUserMocks = vi.hoisted(() => ({
  batchDeletePlatformUsers: vi.fn(),
  listPlatformUsers: vi.fn(),
  getPlatformUserDetail: vi.fn(),
  getPlatformUserRoles: vi.fn(),
  changePlatformUserRoles: vi.fn(),
  precheckPlatformUserRoleChange: vi.fn(),
  createPlatformUser: vi.fn(),
  provisionPlatformUser: vi.fn(),
  readGlobalIdentity: vi.fn(),
  readGlobalIdentityForEdit: vi.fn(),
  updatePlatformUserStatus: vi.fn(),
}))

const platformRoleMocks = vi.hoisted(() => ({
  listPlatformRoleOptions: vi.fn(),
}))
const securityMocks = vi.hoisted(() => ({ status: vi.fn() }))
vi.mock('@tiny-platform/identity-ui/api/security', () => ({ getSecurityStatus: securityMocks.status }))

vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  provisionPlatformUser: platformUserMocks.provisionPlatformUser,
  readGlobalIdentity: platformUserMocks.readGlobalIdentity,
  readGlobalIdentityForEdit: platformUserMocks.readGlobalIdentityForEdit,
}))

const platformRoleApprovalMocks = vi.hoisted(() => ({
  listPlatformRoleAssignmentRequests: vi.fn(),
}))

const platformTenantUserMocks = vi.hoisted(() => ({
  listPlatformTenantUsers: vi.fn(),
  getPlatformTenantUserDetail: vi.fn(),
  joinPlatformTenantMember: vi.fn(),
  removePlatformTenantMember: vi.fn(),
}))

const tenantMocks = vi.hoisted(() => ({
  tenantList: vi.fn(),
  getTenantById: vi.fn(),
}))

const uiMocks = vi.hoisted(() => ({
  confirm: vi.fn(),
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  messageWarning: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  token: 'platform-token',
  fetchWithAuth: vi.fn(),
}))

const presentationState = reactive({ denied: false, loading: false, failed: false, approvalPageDenied: false, sourceSubmitDenied: false, destinationSubmitDenied: false, memberActions: false })
vi.mock('@tiny-platform/access-control-ui/composables/pageNavigation', () => ({ usePageNavigation: () => ({ visible: (path: string) => {
  if (presentationState.denied || authMocks.token === 'platform-no-perm' || !authMocks.token.startsWith('platform-')) return false
  if (path === '/platform/role-assignment-requests') return !presentationState.approvalPageDenied
  return path.endsWith('/tenant-stewardship') ? ['platform-tenant-token','platform-steward-only-token'].includes(authMocks.token) : authMocks.token !== 'platform-steward-only-token'
} }) }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: (page: Ref<string>, active: Ref<boolean>) => ({ visible: (key: string) => {
    if (presentationState.denied || authMocks.token === 'platform-no-perm' || !authMocks.token.startsWith('platform-')) return false
    if (page.value === '/platform/role-assignment-requests') return active.value && key === 'submit'
      && authMocks.token === 'platform-proposer-token' && !presentationState.destinationSubmitDenied
    if (key === 'submit' && presentationState.sourceSubmitDenied) return false
    if (key === 'platform-tenant-membership-join' || key === 'platform-tenant-membership-remove') {
      return authMocks.token === 'platform-tenant-token' && presentationState.memberActions
    }
    if (authMocks.token === 'platform-steward-only-token') return ['tenant-list', 'tenant-list-query'].includes(key)
    if (authMocks.token === 'platform-identity-editor-token') return ['list', 'list-query', 'identity-edit'].includes(key)
    const basic = ['list', 'list-query', 'view']
    if (authMocks.token === 'platform-token') return [...basic, 'batch-delete', 'create', 'edit', 'roles-view', 'roles-edit', 'approval-list', 'identity-edit', 'identity-delete', 'identity-password-reset'].includes(key)
    if (authMocks.token === 'platform-proposer-token') return [...basic, 'roles-view', 'submit'].includes(key)
    if (authMocks.token === 'platform-history-token') return [...basic, 'approval-list'].includes(key)
    if (authMocks.token === 'platform-no-delegation-token') return [...basic, 'roles-view'].includes(key)
    if (authMocks.token === 'platform-tenant-token') return [...basic, 'create', 'edit', 'tenant-list', 'tenant-list-query', 'tenant-view', 'tenant-directory-view'].includes(key)
    return basic.includes(key)
  }, refresh: vi.fn(), clear: vi.fn(), loading: toRef(presentationState, 'loading'), failed: toRef(presentationState, 'failed') }),
}))

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
  currentRoute: { value: { path: '', query: {} as Record<string, unknown> } },
}))

const routeState = reactive({
  path: '/platform/users/governance',
  query: {} as Record<string, unknown>,
})

vi.mock('@tiny-platform/identity-ui/api/platform-user', () => ({
  batchDeletePlatformUsers: platformUserMocks.batchDeletePlatformUsers,
  listPlatformUsers: platformUserMocks.listPlatformUsers,
  getPlatformUserDetail: platformUserMocks.getPlatformUserDetail,
  getPlatformUserRoles: platformUserMocks.getPlatformUserRoles,
  changePlatformUserRoles: platformUserMocks.changePlatformUserRoles,
  precheckPlatformUserRoleChange: platformUserMocks.precheckPlatformUserRoleChange,
  createPlatformUser: platformUserMocks.createPlatformUser,
  updatePlatformUserStatus: platformUserMocks.updatePlatformUserStatus,
}))

vi.mock('@tiny-platform/access-control-ui/api/platform-role', () => ({
  listPlatformRoleOptions: platformRoleMocks.listPlatformRoleOptions,
}))

vi.mock('@tiny-platform/access-control-ui/api/platform-role-approval', () => ({
  listPlatformRoleAssignmentRequests: platformRoleApprovalMocks.listPlatformRoleAssignmentRequests,
}))

vi.mock('@tiny-platform/identity-ui/api/platform-tenant-user', () => ({
  listPlatformTenantUsers: platformTenantUserMocks.listPlatformTenantUsers,
  getPlatformTenantUserDetail: platformTenantUserMocks.getPlatformTenantUserDetail,
  joinPlatformTenantMember: platformTenantUserMocks.joinPlatformTenantMember,
  removePlatformTenantMember: platformTenantUserMocks.removePlatformTenantMember,
}))

vi.mock('@tiny-platform/tenant-ui/api/tenant', () => ({
  tenantList: tenantMocks.tenantList,
  getTenantById: tenantMocks.getTenantById,
}))

vi.mock('ant-design-vue', () => ({
  Modal: { confirm: uiMocks.confirm },
  message: {
    error: uiMocks.messageError,
    success: uiMocks.messageSuccess,
    warning: uiMocks.messageWarning,
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: toRef(() => {
      const permissions = authMocks.token === 'platform-token'
        ? ['platform:user:list', 'platform:user:view', 'platform:user:create', 'platform:user:profile:status', 'platform:role:approval:list', 'platform:user:roles:list', 'platform:user:roles:change', 'platform:role:delegation:grant', 'platform:role:delegation:revoke', 'platform:identity:edit', 'platform:identity:delete', 'platform:identity:password:read', 'platform:identity:password:reset']
        : authMocks.token === 'platform-proposer-token'
          ? ['platform:user:list', 'platform:user:view', 'platform:user:roles:list', 'platform:role:approval:submit']
        : authMocks.token === 'platform-no-delegation-token'
          ? ['platform:user:list', 'platform:user:view', 'platform:user:roles:list', 'platform:user:roles:change']
        : authMocks.token === 'platform-steward-only-token'
          ? ['platform:tenant:list', 'platform:tenant:user:list']
        : authMocks.token === 'platform-readonly-token'
          ? ['platform:user:list', 'platform:user:view']
          : authMocks.token === 'platform-tenant-token'
            ? ['platform:user:list', 'platform:user:view', 'platform:user:create', 'platform:user:profile:status', 'platform:tenant:list', 'platform:tenant:view', 'platform:tenant:user:list', 'platform:tenant:user:view']
            : []
      return {
        ...runtimeState,
        activeScopeType: authMocks.token.startsWith('platform-') ? 'PLATFORM' : 'TENANT',
        authorities: permissions,
      }
    }),
    fetchWithAuth: authMocks.fetchWithAuth,
  }),
}))

vi.mock('vue-router', () => ({
  useRouter: () => routerMocks,
  useRoute: () => routeState,
}))

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

const CardStub = defineComponent({
  props: { title: { type: String, default: '' } },
  template: '<div><div class="card-title">{{ title }}</div><slot /></div>',
})

const TabsStub = defineComponent({
  props: {
    activeKey: { type: String, default: '' },
    destroyInactiveTabPane: { type: Boolean, default: false },
  },
  emits: ['change'],
  template: '<div class="tabs-stub"><slot /></div>',
})

const TabPaneStub = defineComponent({
  props: {
    tab: { type: String, default: '' },
    disabled: { type: Boolean, default: false },
  },
  template: '<div><div class="tab-label">{{ tab }}</div><slot /></div>',
})

const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\', $event)"><slot /></button>',
})

const TableStub = defineComponent({
  props: {
    rowSelection: { type: Object, default: () => ({}) },
    columns: { type: Array, default: () => [] },
    dataSource: { type: Array, default: () => [] },
    rowClassName: { type: [Function, String], default: '' },
  },
  setup(props, { slots }) {
    return () => {
      const columns = Array.isArray(props.columns) ? props.columns : []
      const dataSource = Array.isArray(props.dataSource) ? props.dataSource : []

      if (columns.length > 0) {
        return h(
          'div',
          { class: 'table-stub' },
          dataSource.map((record: any, index: number) =>
            h(
              'div',
              {
                class:
                  typeof props.rowClassName === 'function'
                    ? props.rowClassName(record, index)
                    : props.rowClassName,
              },
              columns.map((column: any) =>
                h(
                  'div',
                  { class: `table-stub-cell-${String(column.dataIndex || column.key || 'unknown')}` },
                  slots.bodyCell
                    ? slots.bodyCell({
                        column,
                        record,
                        index,
                      })
                    : [],
                ),
              ),
            ),
          ),
        )
      }

      return h('div', { class: 'table-stub-default' }, slots.default ? slots.default() : [])
    }
  },
})

const TableColumnStub = defineComponent({
  template: '<div />',
})

const ModalStub = defineComponent({
  props: ['open', 'title', 'confirmLoading', 'footer'],
  emits: ['update:open', 'ok'],
  template: '<div v-if="open"><slot /></div>',
})

const DrawerStub = defineComponent({
  props: ['open', 'title', 'width'],
  emits: ['update:open', 'close'],
  template:
    '<div v-if="open"><button class="drawer-close" @click="$emit(\'update:open\', false); $emit(\'close\')">close</button><slot /><slot name="footer" /></div>',
})

function mountPlatformUsers() {
  return mount(PlatformUsers, {
    global: {
      stubs: {
        'a-card': CardStub,
        'a-tabs': TabsStub,
        'a-tab-pane': TabPaneStub,
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-space': PassThrough,
        'a-input': PassThrough,
        'a-input-number': PassThrough,
        'a-select': PassThrough,
        'a-select-option': PassThrough,
        'a-button': ButtonStub,
        'a-table': TableStub,
        'a-table-column': TableColumnStub,
        'a-tag': PassThrough,
        'a-tooltip': PassThrough,
        'a-dropdown': {
          props: ['open'],
          emits: ['update:open', 'openChange'],
          template: `<div><span @click="$emit('update:open', !open); $emit('openChange', !open)"><slot /></span>
            <div v-if="open" role="menu"><slot name="overlay" /></div></div>`,
        },
        'a-menu': PassThrough,
        'a-menu-item': { template: '<button role="menuitem"><slot /></button>' },
        'a-popover': PassThrough,
        'a-checkbox': PassThrough,
        'a-pagination': PassThrough,
        'a-modal': ModalStub,
        'a-drawer': DrawerStub,
        'a-descriptions': PassThrough,
        'a-descriptions-item': PassThrough,
        'a-spin': PassThrough,
        'a-empty': PassThrough,
        VueDraggable: PassThrough,
      },
    },
  })
}

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

function createFetchResponse(ok: boolean, status: number, payload: Record<string, unknown> = {}) {
  return {
    ok,
    status,
    json: vi.fn().mockResolvedValue(payload),
  }
}

function getPlatformGovernanceTab(wrapper: ReturnType<typeof mountPlatformUsers>) {
  return wrapper.findComponent(PlatformUserGovernanceTab)
}

function getTenantStewardshipTab(wrapper: ReturnType<typeof mountPlatformUsers>) {
  return wrapper.findComponent(PlatformTenantStewardshipTab)
}

describe('PlatformUsers.vue', () => {
  it('opens account editing directly without platform user detail permission', async () => {
    authMocks.token = 'platform-identity-editor-token'
    platformUserMocks.readGlobalIdentityForEdit.mockResolvedValue({ subjectId: '99', scopeType: 'PLATFORM', tenantId: null, permissionsVersion: '1', userId: '1001', revision: '1', builtin: false, definition: { username: 'target', userCode: 'TARGET', enabled: true, accountNonExpired: true, accountNonLocked: true, credentialsNonExpired: true } })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const rowActions = wrapper.get('.table-stub-cell-action')
    expect(rowActions.find('[aria-label="查看平台用户"]').exists()).toBe(false)
    expect(rowActions.find('[aria-label="更多操作"]').exists()).toBe(false)
    await rowActions.get('button[aria-label="编辑统一账号"]').trigger('click')
    await flushPromises()
    expect(platformUserMocks.readGlobalIdentityForEdit).toHaveBeenCalledWith('1001')
    expect(platformUserMocks.readGlobalIdentity).not.toHaveBeenCalled()
    expect(platformUserMocks.getPlatformUserDetail).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('共享身份定义')
    presentationState.denied = true
    await flushPromises()
    expect(wrapper.text()).not.toContain('共享身份定义')
  })

  it('shows loading instead of denial while presentation is pending', async () => {
    presentationState.loading = true
    presentationState.denied = true
    const wrapper = mountPlatformUsers()
    expect(wrapper.text()).toContain('正在加载用户治理')
    expect(wrapper.text()).not.toContain('暂无可访问')
    presentationState.loading = false
    presentationState.denied = false
    await nextTick()
    expect(wrapper.text()).not.toContain('正在加载用户治理')
  })
  it('uses server projection for batch delete and submits current revision after explicit confirmation', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const table = wrapper.findAllComponents(TableStub).find(item => (item.props('dataSource') as any[])?.[0]?.userId === 1001)!
    table.props('rowSelection')!.onChange([1001])
    await nextTick()
    const button = wrapper.findAll('button').find(item => item.text().includes('移除平台资格'))!
    await button.trigger('click')
    expect(platformUserMocks.batchDeletePlatformUsers).not.toHaveBeenCalled()
    const confirm = uiMocks.confirm.mock.calls[0][0]
    expect(confirm.content).toContain('保留统一账号及租户成员资格')
    await confirm.onOk()
    expect(platformUserMocks.batchDeletePlatformUsers).toHaveBeenCalledWith({ commandId: expect.any(String), targets: [{ userId: 1001, expectedRevision: '1' }] })
  })

  it('keeps row selection available and hides batch delete without its projection', async () => {
    authMocks.token = 'platform-readonly-token'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const table = wrapper.findAllComponents(TableStub).find(item => (item.props('dataSource') as any[])?.[0]?.userId === 1001)!
    const selection = table.props('rowSelection')!
    expect(selection.getCheckboxProps).toBeUndefined()
    selection.onChange([1001])
    await nextTick()
    expect(wrapper.text()).not.toContain('移除平台资格')
  })

  it('allows selecting a role-bound user while disabling deletion with a reason', async () => {
    platformUserMocks.listPlatformUsers.mockResolvedValue({ records: [{ userId: 1001, revision: '1', username: 'bound_user', builtin: false, hasPlatformRoleAssignment: true, platformStatus: 'ACTIVE' }], total: 1 })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const table = wrapper.findAllComponents(TableStub).find(item => (item.props('dataSource') as any[])?.[0]?.userId === 1001)!
    const selection = table.props('rowSelection')!
    expect(selection.getCheckboxProps).toBeUndefined()
    selection.onChange([1001])
    await nextTick()
    expect(table.props('rowSelection')!.selectedRowKeys).toEqual([1001])
    const button = wrapper.findAll('button').find(item => item.text().includes('移除平台资格'))!
    expect(button.attributes('disabled')).toBeDefined()
    expect(wrapper.html()).toContain('请先正式撤销角色')
    expect(platformUserMocks.batchDeletePlatformUsers).not.toHaveBeenCalled()
  })

  beforeEach(() => {
    vi.clearAllMocks()
    authMocks.token = 'platform-token'
    presentationState.denied = false
    presentationState.loading = false
    presentationState.failed = false
    presentationState.approvalPageDenied = false
    presentationState.sourceSubmitDenied = false
    presentationState.destinationSubmitDenied = false
    presentationState.memberActions = false
    runtimeState.userId = 99
    runtimeState.activeTenantId = undefined
    runtimeState.permissionsVersion = 1
    authMocks.fetchWithAuth.mockResolvedValue(createFetchResponse(true, 200, {}))
    routerMocks.currentRoute.value = { path: '/platform/users/governance', query: {} }
    routerMocks.push.mockReset().mockImplementation(async to => {
      routerMocks.currentRoute.value = { path: to.path, query: to.query ?? {} }
    })
    routerMocks.replace.mockReset()
    routeState.path = '/platform/users/governance'
    routeState.query = {}
    platformUserMocks.listPlatformUsers.mockResolvedValue({
      records: [{ revision: '1', builtin: false, hasPlatformRoleAssignment: false, userId: 1001, username: 'platform_admin', displayName: 'Platform Admin', platformStatus: 'ACTIVE' }],
      total: 1,
    })
    platformUserMocks.getPlatformUserDetail.mockResolvedValue({
      userId: 1001,
      username: 'platform_admin',
      displayName: 'Platform Admin',
      platformStatus: 'ACTIVE',
    })
    platformUserMocks.getPlatformUserRoles.mockResolvedValue([
      { roleId: 11, code: 'PLATFORM_ADMIN', name: '平台管理员', enabled: true, builtin: true },
    ])
    platformUserMocks.changePlatformUserRoles.mockResolvedValue(undefined)
    platformUserMocks.precheckPlatformUserRoleChange.mockResolvedValue(undefined)
    platformUserMocks.createPlatformUser.mockResolvedValue(undefined)
    platformUserMocks.updatePlatformUserStatus.mockResolvedValue(undefined)
    platformRoleMocks.listPlatformRoleOptions.mockResolvedValue([
      { roleId: 11, code: 'PLATFORM_ADMIN', name: '平台管理员', enabled: true, builtin: true, approvalMode: 'NONE' },
      { roleId: 12, code: 'PLATFORM_AUDITOR', name: '平台审计员', enabled: true, builtin: false, approvalMode: 'ONE_STEP' },
    ])
    platformRoleApprovalMocks.listPlatformRoleAssignmentRequests.mockResolvedValue({ records: [], total: 0 })
    platformTenantUserMocks.listPlatformTenantUsers.mockResolvedValue({
      records: [{ id: '3001', username: 'tenant.alice', userCode: 'ALICE', displayName: 'Alice', membershipId: '39', membershipStatus: 'ACTIVE', membershipRevision: '1', effectiveActive: true }],
      total: 1,
    })
    platformTenantUserMocks.getPlatformTenantUserDetail.mockResolvedValue({
      id: '3001', username: 'tenant.alice', userCode: 'ALICE', displayName: 'Alice',
      membershipId: '39', membershipStatus: 'ACTIVE', membershipRevision: '1', effectiveActive: true,
    })
    tenantMocks.tenantList.mockResolvedValue({
      content: [{ id: 9, code: 'tenant-9', name: 'Tenant 9', enabled: true, lifecycleStatus: 'ACTIVE' }],
      totalElements: 1,
    })
    tenantMocks.getTenantById.mockResolvedValue({
      id: 9,
      code: 'tenant-9',
      name: 'Tenant 9',
      enabled: true,
      lifecycleStatus: 'ACTIVE',
    })
  })

  it('loads platform user governance tab by default under platform scope with read authority', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()

    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(true)
    expect(getTenantStewardshipTab(wrapper).exists()).toBe(false)
    expect(platformUserMocks.listPlatformUsers).toHaveBeenCalledWith({
      current: 1,
      pageSize: 10,
      keyword: undefined,
      enabled: undefined,
      status: undefined,
    })
    expect(tenantMocks.tenantList).not.toHaveBeenCalled()
    expect(wrapper.find('.content-container').exists()).toBe(true)
    expect(wrapper.find('.content-card').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('租户用户代管')
    expect(wrapper.text()).toContain('用户列表')
    expect(wrapper.text()).toContain('新增')
  })

  it('loads tenant stewardship tab when route requests it and tenant authorities are present', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}

    const wrapper = mountPlatformUsers()
    await flushPromises()

    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(false)
    expect(getTenantStewardshipTab(wrapper).exists()).toBe(true)
    expect(platformUserMocks.listPlatformUsers).not.toHaveBeenCalled()
    expect(tenantMocks.tenantList).toHaveBeenCalledWith({
      page: 0,
      size: 100,
    })
    expect((getTenantStewardshipTab(wrapper).vm as any).tenantSelectOptions).toEqual(
      expect.arrayContaining([{ value: 9, label: 'Tenant 9 (tenant-9)' }]),
    )
    expect(wrapper.text()).toContain('租户侧用户列表')
  })

  it('does not render an ungranted page or silently fall back to another page', async () => {
    authMocks.token = 'platform-steward-only-token'
    const wrapper = mountPlatformUsers(); await flushPromises()
    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(false)
    expect(getTenantStewardshipTab(wrapper).exists()).toBe(false)
    expect(platformUserMocks.listPlatformUsers).not.toHaveBeenCalled()
  })

  it('loads tenant candidates in bounded pages without losing earlier options', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}
    tenantMocks.tenantList.mockResolvedValueOnce({
      content: Array.from({ length: 100 }, (_, i) => ({ id: i + 1, code: `tenant-${i + 1}`, name: `Tenant ${i + 1}` })),
      totalElements: 101,
    }).mockResolvedValueOnce({ content: [{ id: 101, code: 'tenant-101', name: 'Tenant 101' }], totalElements: 101 })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getTenantStewardshipTab(wrapper).vm as any
    await tab.loadTenantEntries(true)
    expect(tenantMocks.tenantList).toHaveBeenNthCalledWith(2, { page: 1, size: 100 })
    expect(tab.tenantSelectOptions).toHaveLength(101)
    await tab.loadTenantEntries(true)
    expect(tenantMocks.tenantList).toHaveBeenCalledTimes(2)
  })

  it('renders the exact routed child without duplicating the shared page tabs', async () => {
    authMocks.token = 'platform-tenant-token'
    const wrapper = mountPlatformUsers(); await flushPromises()
    expect(wrapper.findComponent(TabsStub).exists()).toBe(false)
    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(true)
    routeState.path = '/platform/users/tenant-stewardship'; await flushPromises()
    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(false)
    expect(getTenantStewardshipTab(wrapper).exists()).toBe(true)
  })

  it('shows the server builtin flag independently of the username', async () => {
    platformUserMocks.listPlatformUsers.mockResolvedValue({ records: [
      { userId: 42, username: 'initial-account', builtin: true, platformStatus: 'ACTIVE' },
      { userId: 43, username: 'platform_admin', builtin: false, platformStatus: 'ACTIVE' },
    ], total: 2 })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const table = getPlatformGovernanceTab(wrapper).findComponent(TableStub)
    expect(table.findAll('.table-stub-cell-builtin').map(cell => cell.text())).toEqual(['是', '否'])
  })

  it('keeps common actions in the row and protects the current and built-in accounts', async () => {
    platformUserMocks.listPlatformUsers.mockResolvedValue({ records: [
      { userId: 42, username: 'ordinary', builtin: false, platformStatus: 'ACTIVE' },
      { userId: 43, username: 'protected', builtin: true, platformStatus: 'ACTIVE' },
      { userId: 99, username: 'current', builtin: false, platformStatus: 'DISABLED' },
      { userId: 44, username: 'removed', builtin: false, platformStatus: 'REMOVED' },
    ], total: 4 })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const rows = wrapper.findAll('.table-stub-cell-action')
    expect(rows).toHaveLength(4)
    const [ordinary, builtin, current, removed] = rows
    expect(ordinary!.findAll('button').map(button => button.attributes('aria-label')))
      .toEqual(['查看平台用户', '编辑统一账号', '删除统一账号', '更多操作'])
    expect(builtin!.find('[aria-label="删除统一账号"]').exists()).toBe(false)
    expect(current!.find('[aria-label="删除统一账号"]').exists()).toBe(false)
    await ordinary!.get('button[aria-label="更多操作"]').trigger('click')
    expect(ordinary!.get('[role="menu"]').text()).toContain('角色绑定')
    expect(ordinary!.get('[role="menu"]').text()).toContain('重置密码')
    expect(ordinary!.get('[role="menu"]').text()).toContain('停用平台')
    await current!.get('button[aria-label="更多操作"]').trigger('click')
    expect(current!.get('[role="menu"]').text()).not.toContain('重置密码')
    expect(current!.get('[role="menu"]').text()).toContain('恢复平台')
    await removed!.get('button[aria-label="更多操作"]').trigger('click')
    expect(removed!.get('[role="menu"]').text()).not.toMatch(/停用平台|恢复平台/)
  })

  it('opens create drawer with grouped platform profile form sections', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新增'))
    expect(createButton).toBeDefined()

    await createButton!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('账号信息')
    expect(wrapper.text()).toContain('无需提供用户 ID')
  })

  it('keeps a permitted create draft during an unrelated authorization refresh', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    const createButton = wrapper.findAll('button').find(button => button.text() === '新增')
    expect(createButton).toBeDefined()
    await createButton!.trigger('click')
    tab.$.setupState.createForm.username = 'draft_user'
    runtimeState.permissionsVersion++
    await flushPromises()
    expect(tab.$.setupState.createVisible).toBe(true)
    expect(tab.$.setupState.createForm.username).toBe('draft_user')
    expect(platformUserMocks.provisionPlatformUser).not.toHaveBeenCalled()
  })

  it('closes the create draft and clears its passwords when current PBAC denies the action', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    tab.openCreateModal()
    tab.$.setupState.createForm.initialPassword = 'Example-test-1234'
    tab.$.setupState.createForm.confirmPassword = 'Example-test-1234'
    presentationState.denied = true
    await flushPromises()
    expect(tab.$.setupState.createVisible).toBe(false)
    expect(tab.$.setupState.createForm.initialPassword).toBe('')
    expect(tab.$.setupState.createForm.confirmPassword).toBe('')
    expect(platformUserMocks.provisionPlatformUser).not.toHaveBeenCalled()
  })

  it('loads bound role details when opening platform user detail drawer', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()

    await wrapper.get('.table-stub-cell-action button[aria-label="查看平台用户"]').trigger('click')
    await flushPromises()

    expect(platformUserMocks.getPlatformUserDetail).toHaveBeenCalledWith(1001)
    expect(platformUserMocks.getPlatformUserRoles).toHaveBeenCalledWith(1001)
    expect(platformRoleApprovalMocks.listPlatformRoleAssignmentRequests).toHaveBeenCalledWith({
      targetUserId: 1001,
      status: 'PENDING',
      current: 1,
      pageSize: 1,
    })
    expect(wrapper.text()).toContain('平台角色绑定明细')
  })

  it('does not load approval summary without approval permissions', async () => {
    authMocks.token = 'platform-readonly-token'

    const wrapper = mountPlatformUsers()
    await flushPromises()

    const row = wrapper.get('.table-stub-cell-action')
    expect(row.findAll('button').map(button => button.attributes('aria-label'))).toEqual(['查看平台用户'])
    await row.get('button[aria-label="查看平台用户"]').trigger('click')
    await flushPromises()

    expect(platformRoleApprovalMocks.listPlatformRoleAssignmentRequests).not.toHaveBeenCalled()
  })

  it('submits role binding updates through platform user role API', async () => {
    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getPlatformGovernanceTab(wrapper).vm as any).openRoleEditor(1001)
    await flushPromises()
    ;(getPlatformGovernanceTab(wrapper).vm as any).$.setupState.selectedRoleIds = [11, 12]
    await (getPlatformGovernanceTab(wrapper).vm as any).submitRoleEditor()
    await flushPromises()

    expect(platformRoleMocks.listPlatformRoleOptions).toHaveBeenCalledWith({
      limit: 200,
    })
    expect(platformUserMocks.getPlatformUserRoles).toHaveBeenCalledWith(1001)
    expect(platformUserMocks.changePlatformUserRoles).toHaveBeenCalledWith(1001, { addRoleIds: [12], removeRoleIds: [] })
  })

  it('opens a grant draft only for one current row and preserves its exact identity', async () => {
    authMocks.token = 'platform-proposer-token'
    const target = { userId: '9223372036854775807', username: 'platform.operator', displayName: '平台操作员' }
    const other = { userId: '9223372036854775806', username: 'other', displayName: '平台操作员' }
    platformUserMocks.listPlatformUsers.mockResolvedValue({ records: [other, target], total: 2 })
    runtimeState.userId = '9223372036854775805'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper)
    const selection = tab.getComponent(TableStub).props('rowSelection')!
    const toolbarButton = () => tab.findAll('.toolbar-container button').find(button => button.text() === '申请分配角色')
    for (const keys of [[], [target.userId, other.userId], ['7']]) {
      selection.onChange(keys)
      await nextTick()
      expect(toolbarButton()).toBeUndefined()
    }
    selection.onChange([target.userId])
    await nextTick()
    await toolbarButton()!.trigger('click')
    const destination = routerMocks.push.mock.calls[0]![0]
    expect(destination).toEqual({ path: '/platform/role-assignment-requests',
      query: { targetUserId: target.userId, status: 'PENDING', grantIntent: expect.any(String) } })
    expect(takePlatformUserGrantIntent(destination.query.grantIntent, target.userId, runtimeState.userId)).toEqual(target)
    expect(tab.find('[aria-label="更多操作"]').exists()).toBe(false)
    expect(platformUserMocks.getPlatformUserRoles).not.toHaveBeenCalled()
    expect(platformUserMocks.precheckPlatformUserRoleChange).not.toHaveBeenCalled()
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it.each(['sourceSubmitDenied', 'approvalPageDenied', 'destinationSubmitDenied'] as const)(
    'removes the selected grant action when %s and guards a stale click', async denial => {
      authMocks.token = 'platform-proposer-token'
      const wrapper = mountPlatformUsers()
      await flushPromises()
      const tab = getPlatformGovernanceTab(wrapper)
      tab.getComponent(TableStub).props('rowSelection')!.onChange([1001])
      await nextTick()
      const button = tab.findAll('button').find(item => item.text() === '申请分配角色')!
      presentationState[denial] = true
      await button.trigger('click')
      expect(routerMocks.push).not.toHaveBeenCalled()
      expect(tab.text()).not.toContain('申请分配角色')
    },
  )

  it('removes the selected grant target during refresh and after it leaves the current page', async () => {
    authMocks.token = 'platform-proposer-token'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper)
    tab.getComponent(TableStub).props('rowSelection')!.onChange([1001])
    await nextTick()
    const oldButton = tab.findAll('button').find(item => item.text() === '申请分配角色')!
    let finish!: (response: { records: never[]; total: number }) => void
    platformUserMocks.listPlatformUsers.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const refresh = (tab.vm as any).$.setupState.loadData()
    await oldButton.trigger('click')
    expect(tab.text()).not.toContain('申请分配角色')
    finish({ records: [], total: 0 })
    await refresh
    await nextTick()
    expect(tab.text()).not.toContain('申请分配角色')
    expect(routerMocks.push).not.toHaveBeenCalled()
  })

  it('requires a current platform actor and clears the selected user when the actor changes', async () => {
    authMocks.token = 'platform-proposer-token'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper)
    const table = tab.getComponent(TableStub)
    table.props('rowSelection')!.onChange([1001])
    await nextTick()
    expect(tab.text()).toContain('申请分配角色')
    runtimeState.activeTenantId = 9
    await nextTick()
    expect(tab.text()).not.toContain('申请分配角色')
    runtimeState.activeTenantId = undefined
    runtimeState.userId = undefined
    await flushPromises()
    table.props('rowSelection')!.onChange([1001])
    await nextTick()
    expect(tab.text()).not.toContain('申请分配角色')
    runtimeState.userId = '9223372036854775807'
    await flushPromises()
    expect(table.props('rowSelection')!.selectedRowKeys).toEqual([])
    expect(routerMocks.push).not.toHaveBeenCalled()
  })

  it('discards the selected-row intent when navigation fails', async () => {
    authMocks.token = 'platform-proposer-token'
    routerMocks.push.mockRejectedValueOnce(new Error('navigation failed'))
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper)
    tab.getComponent(TableStub).props('rowSelection')!.onChange([1001])
    await nextTick()
    await tab.findAll('button').find(item => item.text() === '申请分配角色')!.trigger('click')
    await flushPromises()
    const { grantIntent } = routerMocks.push.mock.calls[0]![0].query
    expect(takePlatformUserGrantIntent(grantIntent, '1001', 99)).toBeUndefined()
    expect(uiMocks.messageError).toHaveBeenCalledWith('无法打开角色分配申请，请重试')
  })

  it('opens all approval statuses for the selected history row with list permission alone', async () => {
    authMocks.token = 'platform-history-token'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const row = wrapper.get('.table-stub-cell-action')
    expect(row.find('[role="menu"]').exists()).toBe(false)
    await row.get('button[aria-label="更多操作"]').trigger('click')
    const approval = row.get('[role="menuitem"]')
    expect(approval.text()).toBe('查看该用户的审批记录')
    await approval.trigger('click')
    expect(row.find('[role="menu"]').exists()).toBe(false)
    expect(routerMocks.push).toHaveBeenCalledWith({ path: '/platform/role-assignment-requests',
      query: { targetUserId: '1001' } })
    expect(platformUserMocks.precheckPlatformUserRoleChange).not.toHaveBeenCalled()
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it('creates a new platform account with a single command, without an existing identity ID', async () => {
    platformUserMocks.provisionPlatformUser.mockResolvedValue({ userId: '5001', revision: '1',
      subjectId: '99', scopeType: 'PLATFORM', tenantId: null, permissionsVersion: '1',
      profile: { displayName: 'New user', email: '', phone: '' } })
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    tab.openCreateModal()
    tab.$.setupState.createForm = { username: 'new_user', displayName: 'New user',
      initialPassword: 'Example-test-1234', confirmPassword: 'Example-test-1234' }
    await tab.submitCreate()
    expect(platformUserMocks.provisionPlatformUser).toHaveBeenCalledWith(expect.objectContaining({
      username: 'new_user', initialPassword: 'Example-test-1234', profile: { displayName: 'New user', email: '', phone: '' },
    }))
    expect(platformUserMocks.createPlatformUser).not.toHaveBeenCalled()
  })

  it('retains create draft on structured challenge and waits for manual confirmation without login navigation', async () => {
    platformUserMocks.provisionPlatformUser.mockRejectedValueOnce({ response: { status: 428,
      data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:user:create' } } })
    const wrapper = mountPlatformUsers(); await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    tab.openCreateModal()
    tab.$.setupState.createForm = { username: 'new_user', displayName: '', initialPassword: 'Example-test-1234', confirmPassword: 'Example-test-1234' }
    await tab.submitCreate(); await flushPromises()
    expect(wrapper.text()).toContain('创建草稿仅保留在当前表单')
    expect(tab.$.setupState.createForm.initialPassword).toBe('Example-test-1234')
    expect(tab.$.setupState.createForm.confirmPassword).toBe('Example-test-1234')
    expect(platformUserMocks.provisionPlatformUser).toHaveBeenCalledTimes(1)
    expect(routerMocks.push).not.toHaveBeenCalled()
    expect(securityMocks.status).not.toHaveBeenCalled()
    expect(platformUserMocks.createPlatformUser).not.toHaveBeenCalled()
  })

  it('does not offer or open role editing without delegation sources', async () => {
    authMocks.token = 'platform-no-delegation-token'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper)
    expect(tab.get('.table-stub-cell-action').find('[aria-label="更多操作"]').exists()).toBe(false)
    await (tab.vm as any).openRoleEditor(3287)
    expect(platformUserMocks.getPlatformUserRoles).not.toHaveBeenCalled()
    expect(platformRoleMocks.listPlatformRoleOptions).not.toHaveBeenCalled()
    expect(platformUserMocks.precheckPlatformUserRoleChange).not.toHaveBeenCalled()
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it('does not write when exact-delta precheck is denied', async () => {
    platformUserMocks.precheckPlatformUserRoleChange.mockRejectedValueOnce(new Error('delegation denied'))
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    await tab.openRoleEditor(1001)
    tab.$.setupState.selectedRoleIds = []
    await tab.submitRoleEditor()
    expect(platformUserMocks.precheckPlatformUserRoleChange).toHaveBeenCalledWith(1001, { addRoleIds: [], removeRoleIds: [11] })
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it('discards an allowed precheck after the authorization version changes', async () => {
    let resolve!: () => void
    platformUserMocks.precheckPlatformUserRoleChange.mockReturnValueOnce(new Promise<void>(r => { resolve = r }))
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getPlatformGovernanceTab(wrapper).vm as any
    await tab.openRoleEditor(1001)
    tab.$.setupState.selectedRoleIds = []
    const pending = tab.submitRoleEditor()
    runtimeState.permissionsVersion++
    await flushPromises()
    resolve()
    await pending
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it('does not open role editing for a readonly platform principal', async () => {
    authMocks.token = 'platform-readonly-token'

    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getPlatformGovernanceTab(wrapper).vm as any).openRoleEditor(1001)
    await flushPromises()

    expect(platformRoleMocks.listPlatformRoleOptions).not.toHaveBeenCalled()
    expect(platformUserMocks.changePlatformUserRoles).not.toHaveBeenCalled()
  })

  it('does not load platform tabs under tenant scope', async () => {
    authMocks.token = 'tenant-token'

    const wrapper = mountPlatformUsers()
    await flushPromises()

    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(false)
    expect(getTenantStewardshipTab(wrapper).exists()).toBe(false)
    expect(platformUserMocks.listPlatformUsers).not.toHaveBeenCalled()
    expect(tenantMocks.tenantList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('当前页面只支持 PLATFORM 作用域')
  })

  it('hides platform governance when current business capabilities are absent', async () => {
    authMocks.token = 'platform-no-perm'
    const wrapper = mountPlatformUsers()
    await flushPromises()
    expect(getPlatformGovernanceTab(wrapper).exists()).toBe(false)
    expect(platformUserMocks.listPlatformUsers).not.toHaveBeenCalled()
    expect(tenantMocks.tenantList).not.toHaveBeenCalled()
  })

  it('checks tenant detail readability before navigating to tenant detail', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}
    authMocks.fetchWithAuth.mockResolvedValue(createFetchResponse(true, 200, {}))

    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getTenantStewardshipTab(wrapper).vm as any).handleStewardshipTenantChange(9)
    await flushPromises()
    await (getTenantStewardshipTab(wrapper).vm as any).openTenantDetail(
      (getTenantStewardshipTab(wrapper).vm as any).selectedStewardshipTenant,
    )
    await flushPromises()

    expect(authMocks.fetchWithAuth).toHaveBeenCalledWith(
      expect.stringContaining('/sys/tenants/9'),
      expect.objectContaining({
        method: 'GET',
      }),
    )
    expect(routerMocks.push).toHaveBeenCalledWith({
      path: '/platform/tenants/9',
      query: {
        from: '/platform/users/tenant-stewardship?tenantId=9',
      },
    })
  })

  it('confirms the platform target tenant and active member before dispatching their exact revision', async () => {
    authMocks.token = 'platform-tenant-token'
    presentationState.memberActions = true
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = { tenantId: '9' }
    const member = { id: 3001, username: 'tenant.alice', membershipId: '91', membershipRevision: '4' }
    platformTenantUserMocks.listPlatformTenantUsers.mockResolvedValue({ records: [
      { ...member, membershipStatus: 'ACTIVE' },
      { ...member, id: 3002, membershipId: '92', membershipStatus: 'SUSPENDED' },
      { ...member, id: runtimeState.userId, membershipId: '93', membershipStatus: 'ACTIVE' },
    ], total: 3 })
    platformTenantUserMocks.removePlatformTenantMember.mockResolvedValue({ tenantId: '9' })
    const wrapper = mountPlatformUsers()
    const removeButtons = () => wrapper.findAll('button').filter(button => button.text().trim() === '移出')
    await vi.waitFor(() => expect(removeButtons()).toHaveLength(1))
    await removeButtons()[0]!.trigger('click')
    const dialog = wrapper.getComponent(TenantMemberCommandDialog)
    expect(dialog.text()).toContain('目标租户：Tenant 9')
    expect(dialog.text()).toContain('tenant.alice（账号 ID 3001）')
    expect(platformTenantUserMocks.removePlatformTenantMember).not.toHaveBeenCalled()
    dialog.getComponent(ModalStub).vm.$emit('ok')
    await flushPromises()
    expect(platformTenantUserMocks.removePlatformTenantMember).toHaveBeenCalledWith('9', '91', '4')
    expect(wrapper.findComponent(TenantMemberCommandDialog).exists()).toBe(false)
  })

  it('immediately invalidates a platform join draft while the next target is still resolving', async () => {
    authMocks.token = 'platform-tenant-token'
    presentationState.memberActions = true
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = { tenantId: '9' }
    const wrapper = mountPlatformUsers()
    const joinButton = () => wrapper.findAll('button').find(button => button.text() === '添加已有账号')
    await vi.waitFor(() => expect(joinButton()).toBeDefined())
    await joinButton()!.trigger('click')
    const draft = wrapper.getComponent(TenantMemberCommandDialog)
    expect(draft.text()).toContain('目标租户：Tenant 9')
    let resolveTarget!: (target: any) => void
    tenantMocks.getTenantById.mockReturnValueOnce(new Promise(resolve => { resolveTarget = resolve }))
    const tab = getTenantStewardshipTab(wrapper).vm as any
    const switching = tab.handleStewardshipTenantChange(10)
    draft.vm.$emit('confirm')
    await nextTick()
    expect(wrapper.findComponent(TenantMemberCommandDialog).exists()).toBe(false)
    tab.clearStewardshipTenant()
    resolveTarget({ id: 10, name: 'Tenant 10' })
    await switching
    expect(platformTenantUserMocks.listPlatformTenantUsers).not.toHaveBeenCalledWith(expect.objectContaining({ tenantId: 10 }))
    expect(platformTenantUserMocks.joinPlatformTenantMember).not.toHaveBeenCalled()
  })

  it('submits a platform join to the selected tenant and withdraws a new draft when its action is revoked', async () => {
    authMocks.token = 'platform-tenant-token'
    presentationState.memberActions = true
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = { tenantId: '9' }
    platformTenantUserMocks.joinPlatformTenantMember.mockResolvedValue({ tenantId: '9' })
    const wrapper = mountPlatformUsers()
    const joinButton = () => wrapper.findAll('button').find(button => button.text() === '添加已有账号')
    await vi.waitFor(() => expect(joinButton()).toBeDefined())
    await joinButton()!.trigger('click')
    const dialog = wrapper.getComponent(TenantMemberCommandDialog)
    dialog.vm.$emit('update:accountId', String(runtimeState.userId))
    dialog.getComponent(ModalStub).vm.$emit('ok')
    await nextTick()
    expect(dialog.props('error')).toBe('不能变更自己的成员资格')
    expect(platformTenantUserMocks.joinPlatformTenantMember).not.toHaveBeenCalled()
    dialog.vm.$emit('update:accountId', '9007199254740993')
    dialog.getComponent(ModalStub).vm.$emit('ok')
    await vi.waitFor(() => expect(wrapper.findComponent(TenantMemberCommandDialog).exists()).toBe(false))
    expect(platformTenantUserMocks.joinPlatformTenantMember).toHaveBeenCalledWith('9', '9007199254740993')
    await joinButton()!.trigger('click')
    const nextDraft = wrapper.getComponent(TenantMemberCommandDialog)
    presentationState.memberActions = false
    nextDraft.vm.$emit('confirm')
    await nextTick()
    expect(wrapper.findComponent(TenantMemberCommandDialog).exists()).toBe(false)
    expect(platformTenantUserMocks.joinPlatformTenantMember).toHaveBeenCalledTimes(1)
  })

  it('renders only the returned tenant member summary, uses exact detail IDs and applies server sorting', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}
    const member = { id: '9007199254740993', userCode: 'T-001', username: 'tenant.alice', displayName: '租户专用名称',
      membershipId: '250', membershipStatus: 'ACTIVE', membershipRevision: '3', effectiveActive: false }
    platformTenantUserMocks.listPlatformTenantUsers.mockResolvedValue({ records: [member], total: 1 })
    platformTenantUserMocks.getPlatformTenantUserDetail.mockResolvedValue(member)
    const wrapper = mountPlatformUsers()
    await flushPromises()
    await (getTenantStewardshipTab(wrapper).vm as any).handleStewardshipTenantChange(9)
    const table = getTenantStewardshipTab(wrapper).getComponent(TableStub)
    const cols = table.props('columns') as Array<{dataIndex: string; sorter?: boolean}>
    expect(cols.filter(c => c.sorter).map(c => c.dataIndex)).toEqual(['id','username','userCode','displayName'])
    expect(table.get('.table-stub-cell-displayName').text()).toBe('租户专用名称')
    expect(table.get('.table-stub-cell-membershipStatus').text()).toBe('有效')
    expect(table.get('.table-stub-cell-effectiveActive').text()).toBe('否')
    expect(table.find('.table-stub-cell-lockStatus').exists()).toBe(false)
    table.vm.$emit('change', {}, {}, { field: 'displayName', order: 'descend' })
    await flushPromises()
    expect(platformTenantUserMocks.listPlatformTenantUsers).toHaveBeenLastCalledWith(expect.objectContaining({
      tenantId: 9, current: 1, sorterField: 'displayName', sorterOrder: 'descend',
    }))
    const workspace = wrapper.getComponent({ name: 'TenantUserManagementWorkspace' })
    workspace.vm.$emit('update:nameFilter', '  专用名称  ')
    workspace.vm.$emit('search')
    await flushPromises()
    expect(platformTenantUserMocks.listPlatformTenantUsers).toHaveBeenLastCalledWith(expect.objectContaining({ displayName: '专用名称' }))
    await table.get('.table-stub-cell-action button').trigger('click')
    await flushPromises()
    expect(platformTenantUserMocks.getPlatformTenantUserDetail).toHaveBeenCalledWith(9, '9007199254740993')
    const drawer = wrapper.get('.drawer-body')
    expect(drawer.text()).toContain('租户专用名称')
    expect(drawer.text()).toContain('9007199254740993')
    expect(drawer.text()).toContain('有效')
    expect(drawer.text()).not.toMatch(/凭据已过期|账号禁用|锁定状态|失败次数|账号安全状态|活动轨迹/)
  })

  it('discards late stewardship detail after target tenant is cleared', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}
    const wrapper = mountPlatformUsers()
    await flushPromises()
    const tab = getTenantStewardshipTab(wrapper).vm as any
    await tab.handleStewardshipTenantChange(9)
    await flushPromises()
    let resolveDetail!: (value: any) => void
    platformTenantUserMocks.getPlatformTenantUserDetail.mockReturnValueOnce(new Promise(resolve => { resolveDetail = resolve }))
    const pending = tab.showTenantUserDetail({ id: 3001 })
    tab.clearStewardshipTenant()
    resolveDetail({ id: 3001, username: 'stale-secret-user', nickname: 'stale-secret-user' })
    await pending
    await flushPromises()
    expect(wrapper.text()).not.toContain('stale-secret-user')
  })

  it('loads platform bridge user list in-page after selecting a stewardship tenant', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}

    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getTenantStewardshipTab(wrapper).vm as any).handleStewardshipTenantChange(9)
    await flushPromises()

    expect(platformTenantUserMocks.listPlatformTenantUsers).toHaveBeenCalledWith({
      tenantId: 9,
      current: 1,
      pageSize: 10,
      username: undefined,
      displayName: undefined,
    })
    const workspace = wrapper.get('[data-workspace="tenant-user-management"]')
    expect(wrapper.getComponent({ name: 'TenantUserManagementWorkspace' }).props('nameLabel')).toBe('显示名称')
    expect(workspace.text()).toContain('清空租户')
    expect(workspace.text()).toContain('平台详情')
    expect(workspace.text()).toContain('租户侧用户列表')
    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/platform/users/tenant-stewardship',
      query: {
        tenantId: '9',
      },
    })
    expect(authMocks.fetchWithAuth).not.toHaveBeenCalledWith(
      expect.stringContaining('/sys/users/current/active-scope'),
      expect.anything(),
    )
  })

  it('aligns tenant stewardship columns with tenant-side user management structure', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}

    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getTenantStewardshipTab(wrapper).vm as any).handleStewardshipTenantChange(9)
    await flushPromises()

    const tenantColumnLabels = (getTenantStewardshipTab(wrapper).vm as any).columnOptions.map(
      (column: { label: string }) => column.label,
    )
    expect(wrapper.text()).toContain('租户侧用户列表')
    expect(tenantColumnLabels).toEqual(
      expect.arrayContaining([
        '用户 ID', '用户名', '用户编码', '显示名称', '成员资格', '当前有效',
      ]),
    )
  })

  it('restores tenant stewardship context from route query when returning from tenant detail', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {
      tenantId: '9',
    }

    const wrapper = mountPlatformUsers()
    await flushPromises()
    await flushPromises()

    expect(platformTenantUserMocks.listPlatformTenantUsers).toHaveBeenCalledWith({
      tenantId: 9,
      current: 1,
      pageSize: 10,
      username: undefined,
      displayName: undefined,
    })
    expect(wrapper.text()).toContain('清空租户')
    expect((getTenantStewardshipTab(wrapper).vm as any).selectedStewardshipTenant?.id).toBe(9)
  })

  it('clears stewardship tenant through toolbar action', async () => {
    authMocks.token = 'platform-tenant-token'
    routeState.path = '/platform/users/tenant-stewardship'
    routeState.query = {}

    const wrapper = mountPlatformUsers()
    await flushPromises()

    await (getTenantStewardshipTab(wrapper).vm as any).handleStewardshipTenantChange(9)
    await flushPromises()

    const closeButton = wrapper.findAll('button').find((button) => button.text().includes('清空租户'))
    expect(closeButton).toBeDefined()

    await closeButton!.trigger('click')
    await flushPromises()

    expect((getTenantStewardshipTab(wrapper).vm as any).selectedStewardshipTenant).toBeNull()
    expect(routerMocks.replace).toHaveBeenLastCalledWith({
      path: '/platform/users/tenant-stewardship',
      query: {},
    })
  })
  it('keeps an authorized profile while independently denied role details remain unavailable', async () => {
    platformUserMocks.getPlatformUserRoles.mockRejectedValueOnce(new Error('roles denied'))
    const wrapper = mountPlatformUsers(); await flushPromises()
    await getPlatformGovernanceTab(wrapper).vm.showDetail({ userId: 1001 })
    await flushPromises()
    expect(wrapper.text()).toContain('当前无法读取角色绑定明细')
    expect(wrapper.text()).not.toContain('当前可见范围内暂无角色绑定')
  })

  it('discards a late profile response after current authorization changes', async () => {
    let finish!: (value: any) => void
    platformUserMocks.getPlatformUserDetail.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountPlatformUsers(); await flushPromises()
    const pending = getPlatformGovernanceTab(wrapper).vm.showDetail({ userId: 1001 })
    runtimeState.permissionsVersion++
    await flushPromises(); finish({ userId: 1001, username: 'late-secret-profile', platformStatus: 'ACTIVE' })
    await pending; await flushPromises()
    expect(wrapper.text()).not.toContain('late-secret-profile')
  })

  it('clears previously visible rows when the current server query is denied', async () => {
    const wrapper = mountPlatformUsers(); await flushPromises()
    const state = (getPlatformGovernanceTab(wrapper).vm as any).$.setupState
    expect(state.tableData.length).toBe(1)
    platformUserMocks.listPlatformUsers.mockRejectedValueOnce(new Error('revoked'))
    await state.loadData(); await flushPromises()
    expect(state.tableData).toEqual([])
    expect(state.pagination.total).toBe(0)
  })

})

 it('does not fall back to business authorities when the server projection denies both tabs', async () => {
  authMocks.token = 'platform-token'
  presentationState.denied = true
  const wrapper = mountPlatformUsers()
  await flushPromises()
  expect(wrapper.findComponent(PlatformUserGovernanceTab).exists()).toBe(false)
  expect(wrapper.findComponent(PlatformTenantStewardshipTab).exists()).toBe(false)
  presentationState.denied = false
 })
