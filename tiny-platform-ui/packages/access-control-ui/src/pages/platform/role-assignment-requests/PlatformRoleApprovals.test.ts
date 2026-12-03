import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { computed, defineComponent, nextTick, reactive, ref } from 'vue'
import { message, Modal } from 'ant-design-vue'
import { preparePlatformUserGrantIntent } from '@tiny-platform/access-control-ui/composables/platformUserGrantIntent'
import PlatformRoleApprovals from './PlatformRoleApprovals.vue'

enableAutoUnmount(afterEach)

const control = vi.hoisted(() => ({ keys: { value: null as string[] | null }, loading: { value: false } }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({
    visible: (key: string) => control.keys.value === null || control.keys.value.includes(key),
    loading: control.loading,
  }),
}))

const approvalMocks = vi.hoisted(() => ({
  list: vi.fn(),
  precheck: vi.fn(),
  submit: vi.fn(),
  detail: vi.fn(),
  approve: vi.fn(),
  reject: vi.fn(),
  cancel: vi.fn(),
  listRoleOptions: vi.fn(),
  searchUsers: vi.fn(),
}))

const authState = reactive({ userId: 99, permissionsVersion: 1,
  authorities: undefined as string[] | undefined, activeTenantId: null as string | null,
  activeScopeId: null as string | null })

const authMocks = vi.hoisted(() => ({
  token: 't1',
}))

vi.mock('@tiny-platform/access-control-ui/api/platform-role-approval', () => ({
  listPlatformRoleAssignmentRequests: approvalMocks.list,
  searchApprovalTargetUsers: approvalMocks.searchUsers,
  getPlatformRoleAssignmentRequest: approvalMocks.detail,
  submitPlatformRoleAssignmentRequest: approvalMocks.submit,
  precheckPlatformRoleAssignmentRequest: approvalMocks.precheck,
  approvePlatformRoleAssignmentRequest: approvalMocks.approve,
  rejectPlatformRoleAssignmentRequest: approvalMocks.reject,
  cancelPlatformRoleAssignmentRequest: approvalMocks.cancel,
}))

vi.mock('@tiny-platform/access-control-ui/api/platform-role', () => ({
  listPlatformRoleOptions: approvalMocks.listRoleOptions,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: {
      get value() {
        const permissions = authMocks.token === 'no-approval'
          ? ['platform:user:list']
          : authMocks.token === 'submit-only'
            ? ['platform:role:approval:submit']
            : authMocks.token === 'list-and-submit'
              ? ['platform:role:approval:list', 'platform:role:approval:submit']
              : ['platform:role:approval:list', 'platform:role:approval:approve']
        return { ...authState, activeScopeType: 'PLATFORM', authorities: authState.authorities ?? permissions }
      },
    },
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({
  usePlatformScope: () => ({ isPlatformScope: computed(() => true) }),
}))

const approvalPath = '/platform/role-assignment-requests'
const route = reactive({ path: approvalPath, query: {} as Record<string, string | undefined> })
vi.mock('vue-router', () => ({ useRoute: () => route }))

vi.mock('ant-design-vue', async (importOriginal) => {
  const { theme } = await importOriginal<typeof import('ant-design-vue')>()
  const message = { error: vi.fn(), success: vi.fn(), warning: vi.fn() }
  return { theme, message: { ...message, info: vi.fn() }, Modal: { confirm: vi.fn(), info: vi.fn() } }
})

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="icon" /><slot name="content" /><slot name="overlay" /></div>',
})

const TableStub = defineComponent({
  props: ['columns', 'dataSource', 'loading', 'pagination', 'rowKey'],
  template: '<div class="table-stub"><template v-for="record in dataSource" :key="record.id"><slot name="bodyCell" v-for="column in columns" :column="column" :record="record" /></template></div>', 
})

const ModalStub = defineComponent({
  props: ['open', 'title', 'confirmLoading', 'okButtonProps'],
  emits: ['ok', 'cancel', 'update:open'],
  template: `<div v-if="open" class="modal-stub"><slot />
    <button class="confirm" :disabled="okButtonProps?.disabled || confirmLoading" @click="$emit('ok')">确定</button>
    <button class="cancel" @click="$emit('update:open', false); $emit('cancel')">取消</button></div>`,
})

const pickerStubs = {
  'a-select': defineComponent({
    props: ['value', 'options', 'disabled'], emits: ['update:value', 'search'],
    template: `<div>
      <input aria-label="搜索目标用户" @input="$emit('search', $event.target.value)" />
      <select aria-label="选择目标用户" :disabled="disabled" :value="value" @change="$emit('update:value', $event.target.value)">
        <option value=""></option><option v-for="o in options" :value="o.value">{{ o.label }}</option>
      </select>
    </div>`,
  }),
  'a-transfer': defineComponent({
    props: ['dataSource', 'targetKeys', 'disabled'], emits: ['change'],
    template: `<div><label v-for="item in dataSource">{{ item.title }}
      <input :aria-label="item.key" type="checkbox" :disabled="disabled" :checked="targetKeys.includes(item.key)"
        @change="$emit('change', $event.target.checked ? [...targetKeys, item.key] : targetKeys.filter(k => k !== item.key))" />
    </label></div>`,
  }),
}

function mountApprovals(component: any, extraStubs: Record<string, any> = {}) {
  return mount(component, {
    global: {
      stubs: {
        'a-card': PassThrough,
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-input-number': PassThrough,
        'a-select': PassThrough,
        'a-transfer': PassThrough,
        'a-select-option': PassThrough,
        'a-textarea': PassThrough,
        'a-button': defineComponent({ props: ['disabled'], template: '<button :disabled="disabled"><slot name="icon" /><slot /></button>' }),
        'a-tag': PassThrough,
        'a-tooltip': PassThrough,
        'a-space': PassThrough,
        'a-table': TableStub,
        'a-modal': ModalStub,
        PlusOutlined: PassThrough,
        ReloadOutlined: PassThrough,
        ...extraStubs,
      },
    },
  })
}

describe('PlatformRoleApprovals.vue', () => {
  beforeEach(() => {
    control.keys = ref<string[] | null>(null)
    control.loading = ref(false)
    vi.clearAllMocks()
    route.path = approvalPath
    route.query = {}
    authMocks.token = 't1'
    authState.userId = 99
    authState.permissionsVersion = 1
    authState.authorities = undefined
    authState.activeTenantId = null
    authState.activeScopeId = null
    approvalMocks.precheck.mockResolvedValue(undefined)
    approvalMocks.submit.mockResolvedValue({ id: 1, status: 'PENDING' })
    approvalMocks.list.mockResolvedValue({ records: [], total: 0 })
    approvalMocks.listRoleOptions.mockResolvedValue([])
    approvalMocks.searchUsers.mockResolvedValue([])
  })

  it('requires selected presentation as well as the current row decision', async () => {
    control.keys.value = []
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', allowedActions: ['approve', 'reject', 'cancel'] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const labels = () => wrapper.findAll('button').map(button => button.text())
    for (const label of ['发起申请', '详情', '通过', '拒绝', '撤销']) expect(labels()).not.toContain(label)
    control.keys.value = ['submit']
    await nextTick()
    const submit = wrapper.findAll('button').find(button => button.text() === '发起申请')
    expect(submit?.find('[aria-hidden="true"]').exists()).toBe(true)
    control.keys.value = ['approve']
    await nextTick()
    expect(labels()).toContain('通过')
    expect(labels()).not.toContain('详情')
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    await state.openDetail(1)
    expect(state.submitOpen).toBe(false)
    expect(approvalMocks.detail).not.toHaveBeenCalled()
  })

  it('keeps the approval-history filter separate from a new grant target', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    const state = (wrapper.vm as any).$.setupState
    state.filterTargetUserId = 1481
    state.openSubmitModal()
    expect(state.filterTargetUserId).toBe(1481)
    expect(state.submitForm.targetUserId).toBeUndefined()
    expect(state.targetUserOptions).toEqual([])
  })

  it('waits for the submit projection, then prechecks and submits the selected row only on confirmation', async () => {
    const target = { userId: '9007199254740993', username: 'liu', displayName: '刘明' }
    const roleId = '23'
    const payload = { targetUserId: target.userId, roleIds: [roleId], actionType: 'GRANT' }
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId, username: 'untrusted' }
    control.keys.value = []
    control.loading.value = true
    approvalMocks.listRoleOptions.mockResolvedValue([{ roleId, name: '值班人员', code: 'ON_CALL' }])
    approvalMocks.submit.mockResolvedValue([{ id: '80', targetUserId: target.userId, roleId, actionType: 'GRANT', status: 'PENDING' }])
    const wrapper = mountApprovals(PlatformRoleApprovals, pickerStubs)
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()

    control.keys.value = ['submit']
    control.loading.value = false
    await flushPromises()
    const modal = wrapper.get('.modal-stub')
    expect(modal.text()).toContain('liu · 刘明（ID：9007199254740993）')
    expect(modal.text()).not.toContain('untrusted')
    expect(modal.find('[aria-label="搜索目标用户"]').exists()).toBe(false)
    expect(modal.text()).not.toContain('按已知 ID 填写')
    expect(modal.text()).not.toContain('撤销角色授权')
    expect(approvalMocks.listRoleOptions).toHaveBeenCalledExactlyOnceWith({ targetUserId: target.userId, actionType: 'GRANT', limit: 500 })
    expect(modal.get('.confirm').element).toHaveProperty('disabled', true)
    await modal.get('input[aria-label="23"]').setValue(true)
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledWith(payload))
    expect(approvalMocks.searchUsers).not.toHaveBeenCalled()
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    await modal.get('.confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledExactlyOnceWith(payload)
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.list).toHaveBeenLastCalledWith(expect.objectContaining({ targetUserId: target.userId }))

    await wrapper.findAll('button').find(b => b.text() === '发起申请')!.trigger('click')
    expect(wrapper.get('.modal-stub select').element).toHaveProperty('value', '')
    expect(wrapper.get('.modal-stub').text()).toContain('按已知 ID 填写')
    await wrapper.findAll('button').find(b => b.text() === '按已知 ID 填写')!.trigger('click')
    const nextTarget = { userId: '18', username: 'lin' }
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, nextTarget), targetUserId: nextTarget.userId }
    await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('lin（ID：18）')
    expect(wrapper.get('.modal-stub').find('[aria-label="目标用户 ID"]').exists()).toBe(false)
    expect(approvalMocks.listRoleOptions).toHaveBeenLastCalledWith({ targetUserId: '18', actionType: 'GRANT', limit: 500 })
  })

  it('shows the protected-role denial for a selected user and keeps submission disabled', async () => {
    const target = { userId: '17', username: 'target' }
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId }
    approvalMocks.listRoleOptions.mockResolvedValue([{ roleId: '24', name: '治理审批员', code: 'GOV_APPROVER' }])
    approvalMocks.precheck.mockRejectedValueOnce({ response: { status: 403, data: { detail: 'receipt-owned' } } })
    const wrapper = mountApprovals(PlatformRoleApprovals, pickerStubs)
    await flushPromises()
    const modal = wrapper.get('.modal-stub')
    await modal.get('input[aria-label="24"]').setValue(true)
    await vi.waitFor(() => expect(modal.text()).toContain('受管治理角色'))
    expect(modal.get('.confirm').element).toHaveProperty('disabled', true)
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('keeps the second selected draft submitting when the previous request completes', async () => {
    const openFor = (userId: string) => {
      route.query = { targetUserId: userId, grantIntent: preparePlatformUserGrantIntent(99, { userId, username: 'user' + userId }) }
    }
    const pending = (userId: string) => [{ id: userId, targetUserId: userId, roleId: '23', actionType: 'GRANT', status: 'PENDING' }]
    let finishFirst!: (receipt: unknown) => void
    let finishSecond!: (receipt: unknown) => void
    approvalMocks.listRoleOptions.mockResolvedValue([{ roleId: '23', name: '值班人员', code: 'ON_CALL' }])
    approvalMocks.submit.mockImplementationOnce(() => new Promise(resolve => { finishFirst = resolve }))
      .mockImplementationOnce(() => new Promise(resolve => { finishSecond = resolve }))
    const wrapper = mountApprovals(PlatformRoleApprovals, pickerStubs)
    for (const target of ['17', '18']) {
      openFor(target)
      await flushPromises()
      const modal = wrapper.get('.modal-stub')
      expect(modal.text()).toContain('user' + target)
      await modal.get('input[aria-label="23"]').setValue(true)
      await vi.waitFor(() => expect(modal.get('.confirm').element).toHaveProperty('disabled', false))
      await modal.get('.confirm').trigger('click')
    }
    expect(approvalMocks.submit).toHaveBeenCalledTimes(2)
    finishFirst(pending('17'))
    await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('user18')
    expect(wrapper.get('.modal-stub .confirm').element).toHaveProperty('disabled', true)
    expect(message.success).not.toHaveBeenCalled()
    finishSecond(pending('18'))
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(message.success).toHaveBeenCalledOnce()
  })

  it('only filters the queue for direct, mismatched, denied or consumed links', async () => {
    const target = { userId: '17', username: 'target' }
    route.query = { targetUserId: target.userId, status: 'PENDING', grantIntent: 'copied' }
    const wrapper = mountApprovals(PlatformRoleApprovals, pickerStubs)
    await flushPromises()
    expect(approvalMocks.list).toHaveBeenCalledWith(expect.objectContaining({ targetUserId: '17', status: 'PENDING' }))
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    const key = preparePlatformUserGrantIntent(99, target)
    route.query = { grantIntent: key, targetUserId: '18' }
    await flushPromises()
    route.query = { grantIntent: key, targetUserId: target.userId }
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    route.query = { grantIntent: preparePlatformUserGrantIntent(100, target), targetUserId: target.userId }
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    control.keys.value = []
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId }
    await flushPromises()
    control.keys.value = ['submit']
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()

    const validQuery = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId }
    route.query = validQuery
    await flushPromises()
    await wrapper.get('.modal-stub .cancel').trigger('click')
    route.query = {}
    await flushPromises()
    route.query = validQuery
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.listRoleOptions).toHaveBeenCalledOnce()
  })

  it('clears a selected draft on scope change and abandons a pending handoff when the page is deactivated', async () => {
    const target = { userId: '17', username: 'target' }
    const visible = ref(true)
    const host = defineComponent({
      components: { PlatformRoleApprovals }, setup: () => ({ visible }),
      template: '<KeepAlive><PlatformRoleApprovals v-if="visible" /></KeepAlive>',
    })
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId }
    const wrapper = mountApprovals(host, pickerStubs)
    await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('target（ID：17）')
    authState.activeTenantId = '7'
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    authState.activeTenantId = null
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)

    control.loading.value = true
    route.query = { grantIntent: preparePlatformUserGrantIntent(99, target), targetUserId: target.userId }
    await nextTick()
    visible.value = false
    await nextTick()
    control.loading.value = false
    visible.value = true
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.listRoleOptions).toHaveBeenCalledOnce()
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('uses server denial instead of cached authority strings for page admission', async () => {
    approvalMocks.list.mockRejectedValue(new Error('denied'))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(wrapper.text()).toContain('当前无法读取审批队列')
    expect(approvalMocks.list).toHaveBeenCalledOnce()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()
  })

  it('does not manufacture approval actions for a read-only request', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 3, status: 'PENDING', targetUserId: 10,
      targetUsername: 'dongkang', roleId: 7, requestedBy: 8, allowedActions: [] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '通过')).toBe(false)
    expect(approvalMocks.approve).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('dongkang')
    expect(wrapper.text()).not.toContain('dongkang（ID: 10）')
  })

  it('renders distinct user and role columns and identifies the same subjects in decision dialogs', async () => {
    const record = {
      id: 3, targetUserId: '9007199254740993', targetDisplayName: '值班申请人', targetUsername: 'on_call',
      roleId: 7, roleName: '值班人员', roleCode: 'ON_CALL_ROLE', actionType: 'GRANT', status: 'PENDING',
      allowedActions: ['approve', 'reject'],
    }
    approvalMocks.list.mockResolvedValue({ records: [record], total: 1 })
    approvalMocks.detail.mockResolvedValueOnce({ ...record, targetDisplayName: '详情用户', roleName: '详情角色' })
    const { Table } = await vi.importActual<typeof import('ant-design-vue')>('ant-design-vue')
    const wrapper = mountApprovals(PlatformRoleApprovals, { 'a-table': Table })
    await flushPromises()
    expect(wrapper.findAll('thead th').slice(0, 9).map(cell => cell.text())).toEqual([
      'ID', '目标用户展示名', '目标用户名', '目标用户 ID', '角色名称', '角色编码', '动作', '原角色分配 ID', '原分配版本',
    ])
    const row = wrapper.get('tbody tr[data-row-key="3"]')
    expect(row.findAll('td').slice(0, 9).map(cell => cell.text())).toEqual([
      '3', '值班申请人', 'on_call', record.targetUserId, '值班人员', 'ON_CALL_ROLE', 'GRANT', '—', '—',
    ])
    const namesIn = (selector: string) => wrapper.get(selector).findAll('.approval-identity').map(label => ({
      text: label.text().replace(/\s+/g, ''),
      identifier: label.get('.approval-identifier').text(),
    }))
    const decisionNames = [
      { text: '值班申请人on_call', identifier: 'on_call' },
      { text: '值班人员ON_CALL_ROLE', identifier: 'ON_CALL_ROLE' },
    ]
    for (const action of ['详情', '通过', '拒绝']) {
      await row.findAll('button').find(button => button.text() === action)!.trigger('click')
      await flushPromises()
      expect(namesIn('.modal-stub')).toEqual(action === '详情' ? [
        { text: '详情用户on_call', identifier: 'on_call' },
        { text: '详情角色ON_CALL_ROLE', identifier: 'ON_CALL_ROLE' },
      ] : decisionNames)
      expect(wrapper.get('.modal-stub').text()).toContain(record.targetUserId)
      await wrapper.get('.modal-stub .cancel').trigger('click')
    }
  })

  it('keeps equal and missing values in their own columns and preserves historical revoke identifiers', async () => {
    const records = [
      { id: 1, targetDisplayName: 'sam', targetUsername: 'sam', roleName: 'OPS', roleCode: 'OPS' },
      { id: 2, targetDisplayName: '  ', targetUsername: 'lee', roleCode: 'VIEWER' },
      { id: 3, targetUserId: '9007199254740991', roleId: '9007199254740993',
        actionType: 'REVOKE', targetAssignmentId: '9223372036854775807', targetAssignmentRevision: '7' },
      { id: 4, actionType: 'REVOKE', targetAssignmentId: '83', targetAssignmentRevision: null },
      { id: 5, actionType: 'REVOKE', targetAssignmentId: null, targetAssignmentRevision: '5' },
    ]
    approvalMocks.list.mockResolvedValue({ records, total: records.length })
    const { Table } = await vi.importActual<typeof import('ant-design-vue')>('ant-design-vue')
    const wrapper = mountApprovals(PlatformRoleApprovals, { 'a-table': Table })
    await flushPromises()
    const cells = (id: number) => wrapper.get(`tbody tr[data-row-key="${id}"]`).findAll('td')
    expect(cells(1).slice(1, 3).map(cell => cell.text())).toEqual(['sam', 'sam'])
    expect(cells(1).slice(4, 6).map(cell => cell.text())).toEqual(['OPS', 'OPS'])
    expect(cells(2).slice(1, 3).map(cell => cell.text())).toEqual(['—', 'lee'])
    expect(cells(2).slice(4, 6).map(cell => cell.text())).toEqual(['—', 'VIEWER'])
    const historical = cells(3)
    expect(historical.slice(1, 5).map(cell => cell.text())).toEqual(['—', '—', '9007199254740991', '—'])
    expect(historical[5]!.text()).toMatch(/^—\s*角色 ID 9007199254740993$/)
    expect(historical.slice(7, 9).map(cell => cell.text())).toEqual(['9223372036854775807', '7'])
    expect(cells(4).slice(7, 9).map(cell => cell.text())).toEqual(['83', '未记录'])
    expect(cells(5).slice(7, 9).map(cell => cell.text())).toEqual(['未记录', '5'])
  })

  it('keeps proposal entry available when the independent review queue denies access', async () => {
    approvalMocks.list.mockRejectedValue(new Error('queue denied'))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '发起申请')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(true)
    expect(wrapper.find('.modal-stub .confirm').attributes('disabled')).toBeDefined()
    expect(wrapper.find('.table-stub').exists()).toBe(false)
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('synchronously closes review on authority projection drift without a version bump', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: ['approve'] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '通过')!.trigger('click')
    approvalMocks.list.mockResolvedValue({ records: [], total: 0 })
    authState.authorities = []
    await wrapper.find('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.approve).not.toHaveBeenCalled()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
  })

  it.each(['activeTenantId', 'activeScopeId'] as const)('rejects a mixed platform %s', async (key) => {
    authState[key] = '9'
    mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(approvalMocks.list).not.toHaveBeenCalled()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()
  })

  it('loads table when approval list permission present', async () => {
    mountApprovals(PlatformRoleApprovals)
    await nextTick()
    await nextTick()
    expect(approvalMocks.list).toHaveBeenCalled()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()
  })

  it('allows a current server projection without a cached list permission', async () => {
    authMocks.token = 'submit-only'
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(wrapper.text()).not.toContain('当前无法读取审批队列')
    expect(approvalMocks.list).toHaveBeenCalledOnce()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()
  })

  it('loads role options lazily for a user with list and submission permissions', async () => {
    authMocks.token = 'list-and-submit'
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await nextTick()
    await nextTick()

    expect(approvalMocks.list).toHaveBeenCalled()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()

    await wrapper.findAll('button').find(button => button.text().includes('申请'))!.trigger('click')
    await nextTick()
    await nextTick()

    ;(wrapper.vm as any).$.setupState.submitForm.targetUserId = 10
    await flushPromises()
    expect(approvalMocks.listRoleOptions).toHaveBeenCalledWith({ limit: 500, targetUserId: 10, actionType: 'GRANT' })
  })

  it('keeps review open and reports failure when the atomic approval transaction rolls back', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: ['approve'] }], total: 1 })
    approvalMocks.approve.mockRejectedValue(new Error('赋权校验失败'))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '通过')!.trigger('click')
    await wrapper.find('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.approve).toHaveBeenCalledWith(1, undefined, undefined)
    expect(message.error).toHaveBeenCalledWith('赋权校验失败')
    expect(message.success).not.toHaveBeenCalled()
    expect(wrapper.find('.modal-stub').exists()).toBe(true)
    expect(approvalMocks.list).toHaveBeenCalledTimes(1)
  })

  it('preserves approval draft on effect review and only submits after a second click', async () => {
    const digest = 'c'.repeat(64)
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: ['approve'] }], total: 1 })
    approvalMocks.approve.mockRejectedValueOnce({ response: { status: 409, data: { roleAssignmentReview: {
      digest, canConfirm: true, entries: [{ targetUserId: 10, roleId: 7, sourceId: 12,
        action: 'user:read', resourceType: 'user', status: 'CONDITIONAL' }],
    } } } }).mockResolvedValueOnce(undefined)
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '通过')!.trigger('click')
    await wrapper.find('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(true)
    expect(approvalMocks.approve).toHaveBeenCalledTimes(1)
    await (vi.mocked(Modal.confirm).mock.calls[0]![0] as any).onOk(); await flushPromises()
    expect(approvalMocks.approve).toHaveBeenCalledTimes(1)
    await wrapper.find('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.approve).toHaveBeenLastCalledWith(1, undefined, digest)
  })

  it('uses the server object projection without requiring the old approve permission string', async () => {
    authMocks.token = 'list-and-submit'
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: ['approve'] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '通过')).toBe(true)
  })

  it('does not restore an old allowed projection after a newer denied response', async () => {
    let finishOld!: (value: any) => void
    approvalMocks.list.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
      .mockResolvedValueOnce({ records: [{ id: 1, status: 'PENDING', allowedActions: [] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await nextTick()
    await wrapper.find('.action-icon').trigger('click')
    await flushPromises()
    finishOld({ records: [{ id: 1, status: 'PENDING', allowedActions: ['approve'] }], total: 1 })
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '通过')).toBe(false)
  })

  it('loads details through current server authorization rather than reusing the list object', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', reason: '旧说明', allowedActions: [] }], total: 1 })
    approvalMocks.detail.mockResolvedValue({ id: 1, status: 'APPLIED', reason: '当前详情', allowedActions: [] })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '详情')!.trigger('click')
    await flushPromises()
    expect(approvalMocks.detail).toHaveBeenCalledWith(1)
    expect(wrapper.find('.modal-stub').text()).toContain('当前详情')
    expect(wrapper.find('.modal-stub').text()).not.toContain('旧说明')
  })

  it('does not derive row actions from legacy permission strings when the server denies the object', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: [] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '通过')).toBe(false)
  })

  it('closes review and reloads only after approval commits successfully', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 7, requestedBy: 8, allowedActions: ['approve'] }], total: 1 })
    approvalMocks.approve.mockResolvedValue({ id: 1, status: 'APPLIED' })
    approvalMocks.approve.mockResolvedValueOnce({ id: 2, status: 'APPLIED' })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '通过')!.trigger('click')
    await wrapper.find('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(message.success).not.toHaveBeenCalled()
    expect(message.error).toHaveBeenCalledWith('审批结果尚未确认，请重新读取申请状态')
    expect(wrapper.find('.modal-stub').exists()).toBe(true)
    await wrapper.find('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(message.success).toHaveBeenCalledWith('已通过并写入角色绑定')
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.list).toHaveBeenCalledTimes(2)
  })

  it('cannot submit until the exact proposal precheck succeeds and repeats final server authorization', async () => {
    let allow!: () => void
    approvalMocks.precheck.mockImplementationOnce(() => new Promise<void>(resolve => { allow = resolve }))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click')
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.submitForm = { targetUserId: 10, roleIds: [2], actionType: 'GRANT', reason: '' }
    state.submitForm.roleIds = [2]
    await flushPromises()
    expect(wrapper.find('.modal-stub .confirm').attributes('disabled')).toBeDefined()
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    allow(); await flushPromises()
    expect(wrapper.find('.modal-stub .confirm').attributes('disabled')).toBeUndefined()
    approvalMocks.submit.mockRejectedValueOnce(new Error('current authority revoked'))
    await wrapper.find('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledOnce()
    expect(wrapper.find('.modal-stub .confirm').attributes('disabled')).toBeDefined()
    expect(message.success).not.toHaveBeenCalled()
  })

  it('prechecks and submits the full selected role list as one proposal', async () => {
    approvalMocks.submit.mockResolvedValueOnce([
      { id: 1, targetUserId: 10, roleId: 2, actionType: 'GRANT', status: 'PENDING' },
      { id: 2, targetUserId: 10, roleId: 3, actionType: 'GRANT', status: 'PENDING' },
    ])
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click')
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.submitForm = { targetUserId: 10, roleIds: [2, 3], actionType: 'GRANT', reason: '批量申请' }
    state.submitForm.roleIds = [2, 3]
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledWith({ targetUserId: 10, roleIds: [2, 3], actionType: 'GRANT', reason: '批量申请' }))
    await flushPromises()
    await wrapper.find('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledWith({ targetUserId: 10, roleIds: [2, 3], actionType: 'GRANT', reason: '批量申请' })
    expect(message.success).toHaveBeenCalledWith('申请已提交')
  })

  it('discards an old allowed proposal after its target or action changes', async () => {
    let oldAllow!: () => void
    approvalMocks.precheck.mockImplementationOnce(() => new Promise<void>(resolve => { oldAllow = resolve }))
      .mockRejectedValueOnce(new Error('different target denied'))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click'); await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.submitForm = { targetUserId: 10, roleIds: [2], actionType: 'GRANT', reason: '' }
    state.submitForm.roleIds = [2]
    await flushPromises()
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    state.submitForm = { targetUserId: 11, roleIds: [2], assignmentTargets: [], actionType: 'REVOKE', reason: '' }
    state.submitForm.assignmentTargets = [{ roleId: 2, assignmentId: '81', expectedRevision: '4' }]
    state.submitForm.roleIds = [2]
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledTimes(2))
    await flushPromises(); oldAllow(); await flushPromises()
    expect(wrapper.find('.modal-stub .confirm').attributes('disabled')).toBeDefined()
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('discards late role options after current authorization version changes', async () => {
    let oldOptions!: (value: any) => void
    approvalMocks.listRoleOptions.mockImplementationOnce(() => new Promise(resolve => { oldOptions = resolve }))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click')
    ;(wrapper.vm as any).$.setupState.submitForm.targetUserId = 10
    authState.permissionsVersion++
    await flushPromises(); oldOptions([{ roleId: 2, approvalMode: 'ONE_STEP' }]); await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.precheck).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('clears selected roles and ignores late candidates when user or action changes', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click')
    const state = (wrapper.vm as any).$.setupState
    let first!: (value: any) => void
    approvalMocks.listRoleOptions.mockImplementationOnce(() => new Promise(resolve => { first = resolve }))
    state.submitForm.targetUserId = 10
    state.submitForm.roleIds = [2]
    state.submitForm.actionType = 'REVOKE'
    expect(state.submitForm.roleIds).toEqual([])
    await flushPromises()
    first([{ roleId: 2, name: 'stale' }]); await flushPromises()
    expect(state.roleOptions).toEqual([])
    state.submitForm.roleIds = [3]
    state.submitForm.targetUserId = 11
    expect(state.submitForm.roleIds).toEqual([])
    expect(approvalMocks.listRoleOptions).toHaveBeenLastCalledWith({ limit: 500, targetUserId: 11, actionType: 'REVOKE' })
  })

  it('closes a proposal and rejects late allowed precheck after authorization version changes', async () => {
    let allow!: () => void
    approvalMocks.precheck.mockImplementationOnce(() => new Promise<void>(resolve => { allow = resolve }))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text().includes('申请'))!.trigger('click'); await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.submitForm = { targetUserId: 10, roleIds: [2], actionType: 'GRANT', reason: '' }
    state.submitForm.roleIds = [2]
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    await flushPromises(); authState.permissionsVersion++; await flushPromises(); allow(); await flushPromises()
    expect(wrapper.find('.modal-stub').exists()).toBe(false)
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('prechecks and submits the selected absolute expiry without extending it', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    state.submitForm.targetUserId = 10
    state.submitForm.roleIds = [2]
    await nextTick()
    const localEnd = '2099-01-01T10:20:30'
    await wrapper.get('input[aria-label="授权到期时间"]').setValue(localEnd)
    const expected = { targetUserId: 10, roleIds: [2], actionType: 'GRANT',
      requestedEndTime: new Date(localEnd).toISOString() }
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledWith(expect.objectContaining(expected)))
    await flushPromises()
    await wrapper.get('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledWith(expect.objectContaining(expected))
  })

  it('rejects a late precheck for the previous expiry and keeps the changed draft', async () => {
    let finishOld!: () => void
    approvalMocks.precheck.mockImplementationOnce(() => new Promise<void>(resolve => { finishOld = resolve }))
      .mockRejectedValueOnce(new Error('new deadline denied'))
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    state.submitForm.targetUserId = 10
    state.submitForm.requestedEndTime = '2099-01-01T10:20:30'
    state.submitForm.roleIds = [2]
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    await wrapper.get('input[aria-label="授权到期时间"]').setValue('2099-01-01T10:25:30')
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledTimes(2))
    finishOld()
    await flushPromises()
    expect(wrapper.get('.modal-stub .confirm').attributes('disabled')).toBeDefined()
    expect(state.submitForm.requestedEndTime).toBe('2099-01-01T10:25:30')
    expect(state.submitForm.roleIds).toEqual([2])
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('keeps an expired proposal draft but never sends it after a previously successful precheck', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    state.submitForm.targetUserId = 10
    state.submitForm.requestedEndTime = '2099-01-01T10:20:30'
    state.submitForm.roleIds = [2]
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    await flushPromises()
    const clock = vi.spyOn(Date, 'now').mockReturnValue(new Date('2099-01-01T10:20:30').getTime())
    try {
      await wrapper.get('.modal-stub .confirm').trigger('click')
      await flushPromises()
      expect(approvalMocks.submit).not.toHaveBeenCalled()
      expect(state.submitForm.requestedEndTime).toBe('2099-01-01T10:20:30')
      expect(wrapper.find('.modal-stub').exists()).toBe(true)
    } finally { clock.mockRestore() }
  })

  it('keeps a denied submission draft disabled until a new explicit precheck', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    state.submitForm.targetUserId = 10
    state.submitForm.roleIds = [2]
    state.submitForm.reason = '保留申请说明'
    await vi.waitFor(() => expect(state.submitAllowed).toBe(true))
    approvalMocks.submit.mockRejectedValueOnce({ response: { status: 403 } })
    await wrapper.get('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('草稿已保留，请重新核验申请')
    expect(state.submitForm).toMatchObject({ targetUserId: 10, roleIds: [2], reason: '保留申请说明' })
    expect(state.submitAllowed).toBe(false)
    await wrapper.get('.modal-stub .confirm').trigger('click')
    expect(approvalMocks.submit).toHaveBeenCalledOnce()
    await state.checkProposal()
    expect(state.submitAllowed).toBe(true)
    expect(approvalMocks.submit).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('removes expiry when switching to revocation and submits only the explicit revoke proposal', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    state.openSubmitModal()
    state.submitForm.targetUserId = 10
    state.submitForm.requestedEndTime = '2099-01-01T10:20:30'
    state.submitForm.actionType = 'REVOKE'
    state.submitForm.assignmentTargets = [{ roleId: 2, assignmentId: '81', expectedRevision: '4' }]
    state.submitForm.roleIds = [2]
    await nextTick()
    expect(wrapper.find('input[aria-label="授权到期时间"]').exists()).toBe(false)
    expect(state.submitForm.requestedEndTime).toBe('')
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledOnce())
    await flushPromises()
    await wrapper.get('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledWith({ targetUserId: 10, roleIds: [2], actionType: 'REVOKE', reason: undefined, assignmentTargets: [{ roleId: 2, assignmentId: '81', expectedRevision: '4' }] })
  })

  it('selects an expired exact source through real controls and carries its revision to manual submission', async () => {
    const targetUserId = '9007199254740993'
    const roleId = '9007199254740995'
    approvalMocks.searchUsers.mockResolvedValue([{ userId: targetUserId, username: 'target' }])
    approvalMocks.listRoleOptions.mockResolvedValue([{ roleId, name: 'Temporary', code: 'R', assignmentId: '81', assignmentRevision: '4',
      assignmentStartTime: '2026-01-01T00:00:00', assignmentEndTime: '2026-01-02T00:00:00', assignmentStatus: 'ACTIVE', assignmentEffectiveStatus: 'EXPIRED' }])
    const wrapper = mountApprovals(PlatformRoleApprovals, {
      ...pickerStubs,
      'a-radio-group': defineComponent({ props: ['value'], emits: ['update:value'], template: `<div><button aria-label="选择撤销" @click="$emit('update:value','REVOKE')">撤销</button></div>` }),
    })
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '发起申请')!.trigger('click')
    await wrapper.get('.modal-stub input[aria-label="搜索目标用户"]').setValue('target')
    await vi.waitFor(() => expect(approvalMocks.searchUsers).toHaveBeenCalled())
    await flushPromises()
    await wrapper.get('.modal-stub select[aria-label="选择目标用户"]').setValue(targetUserId)
    approvalMocks.listRoleOptions.mockRejectedValueOnce({ response: { status: 503 } })
    await wrapper.get('button[aria-label="选择撤销"]').trigger('click'); await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('无法读取可申请角色')
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '重新选择撤销来源')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('已到期')
    await wrapper.get('input[aria-label="assignment:81"]').setValue(true)
    const payload = { targetUserId, roleIds: [roleId], actionType: 'REVOKE', reason: undefined,
      assignmentTargets: [{ roleId, assignmentId: '81', expectedRevision: '4' }] }
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledWith(payload))
    await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('来源#81 / 修订4')
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    approvalMocks.submit.mockRejectedValueOnce({ response: { status: 409, data: { detail: '角色分配来源已变化' } } })
    await wrapper.get('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledWith(payload)
    expect(wrapper.get('.modal-stub').text()).toContain('请重新选择撤销来源并核验')
    expect(wrapper.get('input[aria-label="assignment:81"]').element).toHaveProperty('checked', true)
    expect(wrapper.get('input[aria-label="assignment:81"]').element).toHaveProperty('disabled', true)
    await wrapper.get('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledTimes(1)
    await wrapper.findAll('button').find(button => button.text() === '重新选择撤销来源')!.trigger('click')
    await flushPromises()
    expect(wrapper.get('input[aria-label="assignment:81"]').element).toHaveProperty('disabled', false)
    expect(wrapper.get('input[aria-label="assignment:81"]').element).toHaveProperty('checked', false)
    await wrapper.get('input[aria-label="assignment:81"]').setValue(true)
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenCalledTimes(2))
    await flushPromises()
    approvalMocks.submit.mockResolvedValueOnce([{ id: '91', targetUserId, roleId, actionType: 'REVOKE',
      status: 'PENDING', targetAssignmentId: '81', targetAssignmentRevision: '5' }])
    await wrapper.get('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(wrapper.get('.modal-stub').text()).toContain('提交结果尚未确认')
    expect(message.success).not.toHaveBeenCalled()
    expect(approvalMocks.submit).toHaveBeenCalledTimes(2)
  })

  it('confirms the grant preview, rechecks it and cancels the submitted request from the refreshed queue', async () => {
    const targetUserId = '17'
    const roleId = '23'
    const digest = 'e'.repeat(64)
    const payload = { targetUserId, roleIds: [roleId], actionType: 'GRANT' }
    const pending = { id: '57', targetUserId, roleId, actionType: 'GRANT', status: 'PENDING', allowedActions: ['cancel'] }
    control.keys.value = ['submit', 'cancel']
    approvalMocks.searchUsers.mockResolvedValue([{ userId: targetUserId, username: 'target' }])
    approvalMocks.listRoleOptions.mockResolvedValue([{ roleId, name: '审批角色', code: 'APPROVAL_ROLE' }])
    approvalMocks.precheck.mockRejectedValueOnce({ response: { status: 409, data: {
      roleAssignmentReview: { digest, canConfirm: true, entries: [] },
    } } })
    approvalMocks.submit.mockResolvedValueOnce([pending])
    approvalMocks.list.mockResolvedValueOnce({ records: [], total: 0 })
      .mockResolvedValueOnce({ records: [pending], total: 1 })
      .mockResolvedValueOnce({ records: [{ ...pending, status: 'CANCELED', allowedActions: [] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals, pickerStubs)
    const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)
    await flushPromises()
    await button('发起申请')!.trigger('click')
    await wrapper.get('.modal-stub input[aria-label="搜索目标用户"]').setValue('target')
    await vi.waitFor(() => expect(wrapper.get('.modal-stub select').text()).toContain('target'))
    await wrapper.get('.modal-stub select').setValue(targetUserId)
    await flushPromises()
    expect(approvalMocks.listRoleOptions).toHaveBeenCalledExactlyOnceWith({ targetUserId, actionType: 'GRANT', limit: 500 })
    await wrapper.get('input[aria-label="23"]').setValue(true)
    await vi.waitFor(() => expect(Modal.confirm).toHaveBeenCalledOnce())
    expect(wrapper.get('.modal-stub .confirm').element).toHaveProperty('disabled', true)
    await vi.mocked(Modal.confirm).mock.calls[0]![0].onOk!()
    expect(approvalMocks.precheck).toHaveBeenCalledTimes(1)
    await button('重新核验申请')!.trigger('click')
    await flushPromises()
    expect(approvalMocks.precheck).toHaveBeenLastCalledWith({ ...payload, activationReviewDigest: digest })
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    await wrapper.get('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledExactlyOnceWith({ ...payload, activationReviewDigest: digest })
    expect(wrapper.text()).toContain('PENDING')
    expect(button('通过')).toBeUndefined()
    await button('撤销')!.trigger('click')
    await flushPromises()
    expect(approvalMocks.cancel).toHaveBeenCalledExactlyOnceWith(pending.id)
    expect(wrapper.text()).toContain('CANCELED')
    expect(button('撤销')).toBeUndefined()
  })

  it('filters grant candidates on the server and requires selecting from the new results', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals, {
      'a-input-search': defineComponent({
        props: ['value'], emits: ['update:value', 'search'],
        template: '<input aria-label="查询可申请角色" :value="value" @input="$emit(\'update:value\', $event.target.value)" @keydown.enter="$emit(\'search\')" />',
      }),
    })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '发起申请')!.trigger('click')
    const state = (wrapper.vm as any).$.setupState
    state.submitForm.targetUserId = 10
    await flushPromises()
    state.submitForm.roleIds = [2]
    const search = wrapper.get('input[aria-label="查询可申请角色"]')
    await search.setValue('  specific-role  ')
    await search.trigger('keydown.enter')
    expect(approvalMocks.listRoleOptions).toHaveBeenLastCalledWith({
      targetUserId: 10, actionType: 'GRANT', limit: 500, keyword: 'specific-role',
    })
    expect(state.submitForm.roleIds).toEqual([])
    expect(approvalMocks.submit).not.toHaveBeenCalled()
  })

  it('prechecks a known exact revoke without catalogue reads and requires manual submission', async () => {
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '发起申请')!.trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '按已知 ID 填写')!.trigger('click')
    const state = (wrapper.vm as any).$.setupState
    state.submitForm.actionType = 'REVOKE'
    await nextTick()
    await wrapper.get('input[aria-label="目标用户 ID"]').setValue('9007199254740993')
    await wrapper.get('input[aria-label="平台角色 ID"]').setValue('9007199254740995')
    await wrapper.get('input[aria-label="原分配 ID"]').setValue('81')
    expect(approvalMocks.precheck).not.toHaveBeenCalled()
    approvalMocks.precheck.mockRejectedValueOnce({ response: { status: 409, data: { detail: '角色分配来源已变化' } } })
    const revision = wrapper.get('input[aria-label="原分配修订号"]')
    await revision.setValue('4')
    await vi.waitFor(() => expect(wrapper.get('.modal-stub').text()).toContain('角色分配来源已变化'))
    await wrapper.get('.modal-stub .confirm').trigger('click')
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    await revision.setValue('5')
    const payload = { targetUserId: '9007199254740993', roleIds: ['9007199254740995'], actionType: 'REVOKE', reason: undefined,
      assignmentTargets: [{ roleId: '9007199254740995', assignmentId: '81', expectedRevision: '5' }] }
    await vi.waitFor(() => expect(approvalMocks.precheck).toHaveBeenLastCalledWith(payload))
    await flushPromises()
    expect(approvalMocks.listRoleOptions).not.toHaveBeenCalled()
    expect(approvalMocks.searchUsers).not.toHaveBeenCalled()
    expect(approvalMocks.submit).not.toHaveBeenCalled()
    approvalMocks.submit.mockResolvedValueOnce([{ id: '91', targetUserId: payload.targetUserId, roleId: payload.roleIds[0],
      actionType: 'REVOKE', status: 'PENDING', targetAssignmentId: '81', targetAssignmentRevision: '5' }])
    await wrapper.get('.modal-stub .confirm').trigger('click')
    await flushPromises()
    expect(approvalMocks.submit).toHaveBeenCalledExactlyOnceWith(payload)
    expect(message.success).toHaveBeenCalledWith('申请已提交')
  })

  it('shows immutable exact source identity to the independent reviewer', async () => {
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10, roleId: 7,
      requestedBy: 8, actionType: 'REVOKE', targetAssignmentId: '81', targetAssignmentRevision: '4', allowedActions: ['approve'] }], total: 1 })
    approvalMocks.approve.mockResolvedValue({ id: 1, status: 'APPLIED', targetAssignmentId: '81', targetAssignmentRevision: '4' })
    const wrapper = mountApprovals(PlatformRoleApprovals); await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '通过')!.trigger('click')
    expect(wrapper.get('.modal-stub').text()).toContain('仅撤销来源 #81（修订 4）')
    expect(wrapper.find('input[aria-label="授权到期时间"]').exists()).toBe(false)
    await wrapper.get('.modal-stub .confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.approve).toHaveBeenCalledWith(1, undefined, undefined)
    expect(message.success).toHaveBeenCalledWith('已撤销来源 #81')
  })

  it('explains an unbound legacy revoke and retains rejection without offering approval', async () => {
    const id = '9007199254740993'
    const legacy = { id, status: 'PENDING', targetUserId: 10, roleId: 7, requestedBy: 8,
      actionType: 'REVOKE', targetAssignmentId: null, targetAssignmentRevision: null, allowedActions: ['approve', 'reject', 'cancel'] }
    approvalMocks.list.mockResolvedValue({ records: [legacy], total: 1 })
    approvalMocks.detail.mockResolvedValue(legacy)
    const wrapper = mountApprovals(PlatformRoleApprovals); await flushPromises()
    expect(wrapper.text()).toContain('旧撤销申请未绑定来源')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('通过')
    expect(wrapper.findAll('button').map(button => button.text())).toContain('撤销')
    await wrapper.findAll('button').find(button => button.text() === '详情')!.trigger('click'); await flushPromises()
    expect(approvalMocks.detail).toHaveBeenCalledWith(id)
    expect(wrapper.get('.modal-stub').text()).toContain('历史申请未绑定明确来源')
    await wrapper.findAll('button').find(button => button.text() === '拒绝')!.trigger('click'); await flushPromises()
    const rejectDialog = wrapper.findAllComponents(ModalStub).find(dialog => dialog.props('title') === '审批拒绝' && dialog.props('open'))!
    await rejectDialog.get('.confirm').trigger('click'); await flushPromises()
    expect(approvalMocks.reject).toHaveBeenCalledWith(id, undefined)
    expect(approvalMocks.approve).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '撤销')!.trigger('click'); await flushPromises()
    expect(approvalMocks.cancel).toHaveBeenCalledWith(id)
  })

  it('shows the requested expiry to the reviewer and rechecks it on approval click', async () => {
    const requestedEndTime = '2099-01-01T02:20:30Z'
    approvalMocks.list.mockResolvedValue({ records: [{ id: 1, status: 'PENDING', targetUserId: 10,
      roleId: 2, requestedBy: 8, actionType: 'GRANT', requestedEndTime, allowedActions: ['approve'] }], total: 1 })
    const wrapper = mountApprovals(PlatformRoleApprovals)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '通过')!.trigger('click')
    expect(wrapper.get('.modal-stub').text()).toContain('审批不改变该期限')
    expect(wrapper.get('.modal-stub').text()).toContain(new Date(requestedEndTime).toLocaleString())
    expect(wrapper.find('input[aria-label="授权到期时间"]').exists()).toBe(false)
    const clock = vi.spyOn(Date, 'now').mockReturnValue(Date.parse(requestedEndTime))
    try {
      await wrapper.get('.modal-stub .confirm').trigger('click')
      await flushPromises()
      expect(approvalMocks.approve).not.toHaveBeenCalled()
    } finally { clock.mockRestore() }
  })

})
