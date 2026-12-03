import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const control = vi.hoisted(() => ({ keys: { value: null as string[] | null } }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({ visible: (key: string) => control.keys.value === null || control.keys.value.includes(key) }),
}))

const apiMocks = vi.hoisted(() => ({
  listAuditLogs: vi.fn(),
  getAuthorizationAuditSummary: vi.fn(),
  exportAuthorizationAuditLogs: vi.fn(),
  purgeAuditLogs: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

vi.mock('@tiny-platform/audit-ui/api/audit', () => ({
  listAuditLogs: apiMocks.listAuditLogs,
  getAuthorizationAuditSummary: apiMocks.getAuthorizationAuditSummary,
  exportAuthorizationAuditLogs: apiMocks.exportAuthorizationAuditLogs,
  purgeAuditLogs: apiMocks.purgeAuditLogs,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
  }),
}))

vi.mock('ant-design-vue', () => ({
  message: {
    success: vi.fn(),
    error: vi.fn(),
    warning: vi.fn(),
  },
  Modal: {
    confirm: vi.fn(),
  },
}))

import { message } from 'ant-design-vue'
import AuthorizationAudit from '@tiny-platform/audit-ui/pages/audit/AuthorizationAudit.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="content" /><slot name="icon" /></div>',
})

const InputStub = defineComponent({
  props: { value: [String, Number], placeholder: String },
  emits: ['update:value'],
  template:
    '<input :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const SelectStub = defineComponent({
  props: { value: String, options: { type: Array, default: () => [] } },
  emits: ['update:value'],
  template: '<select :value="value" @change="$emit(\'update:value\', $event.target.value)"><option v-for="option in options" :value="option.value">{{ option.label }}</option></select>',
})

const ButtonStub = defineComponent({
  props: { disabled: Boolean, loading: Boolean },
  emits: ['click'],
  template: '<button :disabled="disabled" @click="$emit(\'click\', $event)"><slot /><slot name="icon" /></button>',
})

const TableStub = defineComponent({
  props: {
    columns: { type: Array, default: () => [] },
    dataSource: { type: Array, default: () => [] },
  },
  setup(props, { slots }) {
    return () =>
      h(
        'div',
        {},
        (props.dataSource as Record<string, unknown>[]).map((record) =>
          h(
            'div',
            { class: 'audit-row', 'data-id': String(record.id ?? '') },
            (props.columns as { key?: string; dataIndex?: string }[]).map((column) =>
              h(
                'div',
                { class: `col-${column.key ?? column.dataIndex ?? 'unknown'}` },
                slots.bodyCell?.({ column, record }) ?? String(record[column.dataIndex ?? column.key ?? ''] ?? ''),
              ),
            ),
          ),
        ),
      )
  },
})

const RangePickerStub = defineComponent({
  emits: ['update:value'],
  setup(_, { emit }) {
    return () =>
      h(
        'button',
        {
          class: 'range-picker',
          onClick: () =>
            emit('update:value', [
              { toISOString: () => '2026-03-01T00:00:00.000Z' },
              { toISOString: () => '2026-03-02T23:59:59.000Z' },
            ]),
        },
        'range',
      )
  },
})

async function flushPromises() {
  for (let index = 0; index < 6; index += 1) {
    await Promise.resolve()
  }
  await nextTick()
}

function createSessionPrincipal(payload: Record<string, unknown>) {
  return payload
}

function mountView() {
  return mount(AuthorizationAudit, {
    global: {
      stubs: {
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-input': InputStub,
        'a-select': SelectStub,
        'a-range-picker': RangePickerStub,
        'a-button': ButtonStub,
        'a-tooltip': PassThrough,
        'a-table': TableStub,
        'a-pagination': PassThrough,
        'a-tag': PassThrough,
        'a-modal': defineComponent({ props: { open: Boolean }, emits: ['ok','cancel'],
          template: '<div v-if="open" data-retention-modal><slot/><button data-retention-confirm @click="$emit(\'ok\')">confirm retention</button></div>' }),
        'a-input-number': InputStub,
        ReloadOutlined: defineComponent({ template: '<span>↻</span>' }),
        DeleteOutlined: defineComponent({ template: '<span>✖</span>' }),
      },
    },
  })
}

describe('AuthorizationAudit.vue', () => {
  it('shows actual decision results and leaves non-decisions neutral', async () => {
    apiMocks.listAuditLogs.mockResolvedValue({ content: [
      { id: 1, eventType: 'PBAC_DECISION', result: 'ALLOW' },
      { id: 2, eventType: 'PBAC_DECISION', result: 'DENY' },
      { id: 3, eventType: 'PBAC_SOURCE_PRECONDITION', result: 'NOT_APPLICABLE' },
    ], totalElements: 3 })
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.find('[data-id="1"] .col-result [color="green"]').exists()).toBe(true)
    expect(wrapper.find('[data-id="2"] .col-result [color="red"]').exists()).toBe(true)
    expect(wrapper.find('[data-id="3"] .col-result [color]').exists()).toBe(false)
    const resultSelect = wrapper.findAllComponents(SelectStub).find(component =>
      (component.props().options as { value: string }[]).some(option => option.value === 'NOT_APPLICABLE'))
    expect(resultSelect).toBeDefined()
    resultSelect!.vm.$emit('update:value', 'NOT_APPLICABLE')
    await nextTick()
    await wrapper.findAll('button').find(button => button.text().includes('搜索'))!.trigger('click')
    await flushPromises()
    expect(apiMocks.listAuditLogs).toHaveBeenLastCalledWith(expect.objectContaining({ result: 'NOT_APPLICABLE' }), 'platform')
    wrapper.unmount()
  })
  beforeEach(() => {
    control.keys = ref<string[] | null>(null)
    vi.clearAllMocks()
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:authorization-audit'),
      revokeObjectURL: vi.fn(),
    })
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    authMocks.authUser = ref<Record<string, unknown> | null>(null)
    authMocks.authUser.value = {
      ...createSessionPrincipal({
        authorities: ['system:audit:auth:view', 'system:audit:auth:export'],
        activeScopeType: 'PLATFORM',
      }),
    }
    apiMocks.listAuditLogs.mockResolvedValue({
      content: [
        {
          id: 1,
          tenantId: 9,
          eventType: 'ROLE_ASSIGNMENT_GRANT',
          actorUserId: 3,
          targetUserId: 7,
          scopeType: 'TENANT',
          scopeId: '9',
          roleId: 11,
          module: 'iam',
          resourcePermission: 'system:user:assign-role',
          eventDetail: '{"userId":7}',
          result: 'SUCCESS',
          resultReason: null,
          ipAddress: '127.0.0.1',
          createdAt: '2026-03-19T10:00:00',
        },
      ],
      totalElements: 1,
    })
    apiMocks.getAuthorizationAuditSummary.mockResolvedValue({
      totalCount: 8,
      decisionAllowCount: 3,
      decisionDenyCount: 1,
      sourceRejectedCount: 2,
      mutationSuccessCount: 1,
      otherCount: 1,
      eventTypeCounts: [{ eventType: 'ROLE_ASSIGNMENT_GRANT', count: 5 }],
    })
    apiMocks.exportAuthorizationAuditLogs.mockResolvedValue(new Blob(['csv']))
  })

  it('keeps source rejection separate from final decisions and business commits', async () => {
    apiMocks.getAuthorizationAuditSummary.mockResolvedValue({
      totalCount: '1', decisionAllowCount: '0', decisionDenyCount: '0',
      sourceRejectedCount: '1', mutationSuccessCount: '0', otherCount: '0',
      eventTypeCounts: [{ eventType: 'PBAC_SOURCE_PRECONDITION', count: 1 }],
    })
    const wrapper = mountView()
    await flushPromises()
    const cards = Object.fromEntries(wrapper.findAll('.summary-card').map(card => [
      card.find('.summary-label').text(), card.find('.summary-value').text(),
    ]))
    expect(cards).toEqual({
      '审计记录总数': '1', '最终决策允许': '0', '最终决策拒绝': '0',
      '来源校验拒绝': '1', '业务提交成功': '0', '其他记录': '0',
    })
    expect(wrapper.text()).toContain('同一次操作可能产生多条记录')
  })

  it('should not load data without a session', async () => {
    authMocks.authUser.value = null

    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.listAuditLogs).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('授权审计日志需要额外授权')
  })

  it('should load audit data and submit search filters', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.listAuditLogs).toHaveBeenCalledWith(
      expect.objectContaining({
        page: 0,
        size: 10,
      }),
      'platform',
    )
    expect(apiMocks.getAuthorizationAuditSummary).toHaveBeenCalledWith({}, 'platform')
    expect(wrapper.text()).toContain('ROLE_ASSIGNMENT_GRANT')
    expect(wrapper.text()).toContain('审计记录总数')
    expect(wrapper.text()).toContain('8')

    const inputs = wrapper.findAll('input')
    const tenantIdInput = inputs.find((input) => input.attributes('placeholder') === '请输入租户ID')
    const targetUserInput = inputs.find((input) => input.attributes('placeholder') === '请输入用户ID')
    const allSelectInputs = wrapper.findAll('select')
    const eventTypeInput = allSelectInputs[0]
    const carrierTypeInput = allSelectInputs[2]
    const decisionInput = allSelectInputs[3]
    const requirementGroupInput = inputs.find((input) => input.attributes('placeholder') === '如 0')
    await tenantIdInput?.setValue('9')
    await eventTypeInput?.setValue('ROLE_ASSIGNMENT_GRANT')
    await targetUserInput?.setValue('7')
    await carrierTypeInput?.setValue('api_endpoint')
    await requirementGroupInput?.setValue('0')
    await decisionInput?.setValue('DENY')
    await wrapper.find('.range-picker').trigger('click')
    const searchButton = wrapper
      .findAll('button')
      .find((button) => button.text().includes('搜索'))
    expect(searchButton).toBeTruthy()
    await searchButton!.trigger('click')
    await flushPromises()

    expect(apiMocks.listAuditLogs).toHaveBeenLastCalledWith(
      expect.objectContaining({
        page: 0,
        size: 10,
        tenantId: '9',
        eventType: 'ROLE_ASSIGNMENT_GRANT',
        targetUserId: '7',
        carrierType: 'api_endpoint',
        requirementGroup: 0,
        decision: 'DENY',
        startTime: '2026-03-01T00:00:00.000Z',
        endTime: '2026-03-02T23:59:59.000Z',
      }),
      'platform',
    )

    expect(apiMocks.getAuthorizationAuditSummary).toHaveBeenLastCalledWith(
      expect.objectContaining({
        tenantId: '9',
        eventType: 'ROLE_ASSIGNMENT_GRANT',
        targetUserId: '7',
        carrierType: 'api_endpoint',
        requirementGroup: 0,
        decision: 'DENY',
        startTime: '2026-03-01T00:00:00.000Z',
        endTime: '2026-03-02T23:59:59.000Z',
      }),
      'platform',
    )
  })

  it('keeps list access but omits unselected audit commands', async () => {
    control.keys.value = []
    const wrapper = mountView()
    await nextTick()
    expect(wrapper.text()).not.toContain('导出 CSV')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('清理日志')
    expect(apiMocks.listAuditLogs).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('should export audit logs with current filters', async () => {
    const wrapper = mountView()
    await flushPromises()

    const inputs = wrapper.findAll('input')
    const tenantIdInput = inputs.find((input) => input.attributes('placeholder') === '请输入租户ID')
    const reasonInput = inputs.find((input) => input.attributes('placeholder') === '用于高敏感治理导出')
    const ticketInput = inputs.find((input) => input.attributes('placeholder') === '可选，用于审计追踪')
    const allSelectInputs = wrapper.findAll('select')
    const carrierTypeInput = allSelectInputs[2]
    const decisionInput = allSelectInputs[3]
    const requirementGroupInput = inputs.find((input) => input.attributes('placeholder') === '如 0')
    await tenantIdInput?.setValue('9')
    await reasonInput?.setValue('incident-check')
    await ticketInput?.setValue('TICKET-9')
    await carrierTypeInput?.setValue('ui_action')
    await requirementGroupInput?.setValue('1')
    await decisionInput?.setValue('ALLOW')

    const buttons = wrapper.findAll('button')
    const exportButton = buttons.find((button) => button.text().includes('导出 CSV'))
    expect(exportButton).toBeTruthy()
    await exportButton!.trigger('click')
    await flushPromises()

    expect(apiMocks.exportAuthorizationAuditLogs).toHaveBeenCalledWith({
      tenantId: '9',
      carrierType: 'ui_action',
      requirementGroup: 1,
      decision: 'ALLOW',
      reason: 'incident-check',
      ticketId: 'TICKET-9',
    }, 'platform')
  })
  it('cancels an unsubmitted purge when its presentation selection is revoked', async () => {
    control.keys.value = ['audit-authorization-purge']
    const wrapper = mountView()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text().includes('清理日志'))!.trigger('click')
    expect(wrapper.find('[data-retention-modal]').exists()).toBe(true)
    control.keys.value = []
    await nextTick()
    expect(wrapper.find('[data-retention-modal]').exists()).toBe(false)
    expect(apiMocks.purgeAuditLogs).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('closes retention on authorization change and discards the pending success', async () => {
    let finish!: (value: unknown) => void
    apiMocks.purgeAuditLogs.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text().includes('清理日志'))!.trigger('click')
    await wrapper.find('[data-retention-confirm]').trigger('click')
    expect(apiMocks.purgeAuditLogs).toHaveBeenCalledWith(90, 'platform')
    authMocks.authUser.value = { ...authMocks.authUser.value, permissionsVersion: 'revoked' }
    await nextTick()
    expect(wrapper.find('[data-retention-modal]').exists()).toBe(false)
    finish({ deleted: 1 })
    await flushPromises()
    expect(message.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('drops an export response when authorization changes before download', async () => {
    let finish!: (value: Blob) => void
    apiMocks.exportAuthorizationAuditLogs.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text().includes('导出 CSV'))!.trigger('click')
    authMocks.authUser.value = { ...authMocks.authUser.value, permissionsVersion: 'revoked-export' }
    await nextTick()
    finish(new Blob(['stale']))
    await flushPromises()
    expect(window.URL.createObjectURL).not.toHaveBeenCalled()
    expect(message.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('does not restore rows from a previous authorization context', async () => {
    let finish!: (value: unknown) => void
    apiMocks.listAuditLogs.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await nextTick()
    apiMocks.listAuditLogs.mockResolvedValue({ content: [], totalElements: 0 })
    authMocks.authUser.value = { ...authMocks.authUser.value, permissionsVersion: 'revoked-list' }
    await flushPromises()
    finish({ content: [{ id: 999, eventType: 'STALE' }], totalElements: 1 })
    await flushPromises()
    expect(wrapper.find('[data-id="999"]').exists()).toBe(false)
    wrapper.unmount()
  })

})
