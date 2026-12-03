import { mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, h, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({
  auditList: vi.fn(),
  readSchedulingAudit: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
  messageWarning: vi.fn(),
}))

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  auditList: apiMocks.auditList,
  readSchedulingAudit: apiMocks.readSchedulingAudit,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  throttle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
  }),
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: uiMocks.messageError,
    warning: uiMocks.messageWarning,
  },
}))

import Audit from '@tiny-platform/scheduling-ui/pages/Audit.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="content" /><slot name="icon" /></div>',
})

const InputStub = defineComponent({
  props: { value: [String, Number], placeholder: String },
  emits: ['update:value'],
  template:
    '<input :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const ButtonStub = defineComponent({
  props: {
    disabled: Boolean,
    loading: Boolean,
  },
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

async function flushPromises() {
  for (let index = 0; index < 6; index += 1) {
    await Promise.resolve()
  }
  await nextTick()
}

function mountView() {
  return mount(Audit, {
    global: {
      stubs: {
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-select': InputStub,
        'a-select-option': PassThrough,
        'a-button': ButtonStub,
        'a-tooltip': PassThrough,
        'a-table': TableStub,
        'a-modal': defineComponent({
          props: ['open', 'footer'],
          template: '<div v-if="open"><slot /></div>',
        }),
        'a-tag': PassThrough,
        'a-descriptions': PassThrough,
        'a-descriptions-item': PassThrough,
        ReloadOutlined: defineComponent({ template: '<span>↻</span>' }),
      },
    },
  })
}

function findRow(wrapper: ReturnType<typeof mountView>, id: number) {
  return wrapper.get(`.audit-row[data-id="${id}"]`)
}

function findButtonByText(wrapper: ReturnType<typeof mountView> | ReturnType<typeof findRow>, text: string) {
  return wrapper.findAll('button').find((button) => button.text().includes(text))
}

function createSessionPrincipal(authorities: string[]) {
  return { id: '7', activeScopeType: 'TENANT', activeScopeId: '88', permissionsVersion: '1', authorities: authorities }
}

describe('Audit.vue', () => {
  it('requires the selected audit detail presentation in addition to business read permission', async () => {
    configureSchedulingTestHost(() => authMocks.authUser.value, () => false)
    const wrapper = mountView(); await flushPromises()
    expect(findButtonByText(wrapper, '查看详情')).toBeUndefined()
    await (wrapper.vm as any).$.setupState.handleViewDetail('1')
    expect(apiMocks.readSchedulingAudit).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  beforeEach(() => {
    configureSchedulingTestHost(() => authMocks.authUser.value)
    vi.clearAllMocks()
    authMocks.authUser.value = reactive({
      ...createSessionPrincipal(['scheduling:audit:list', 'scheduling:audit:read']),
    })
    apiMocks.readSchedulingAudit.mockResolvedValue({ id: '1', recordTenantId: '88', objectType: 'chain', objectId: '10', action: 'TRIGGER', performedBy: 'alice', createdAt: '2026-03-10', detail: '{"runId":77}' })
    apiMocks.auditList.mockResolvedValue({
      records: [
        {
          id: '1',
          recordTenantId: '88',
          objectType: 'chain',
          objectId: '10',
          action: 'TRIGGER',
          performedBy: 'alice',
          createdAt: '2026-03-10 10:00:00',
        },
      ],
      total: 1,
    })
  })

  it('should load audit list and support search/reset/refresh', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.auditList).toHaveBeenCalledWith(
      expect.objectContaining({
        current: 1,
        pageSize: 10,
      }),
      false,
    )

    await findButtonByText(wrapper, '搜索')?.trigger('click')
    await flushPromises()
    await findButtonByText(wrapper, '重置')?.trigger('click')
    await flushPromises()

    expect(apiMocks.auditList).toHaveBeenCalledTimes(3)
  })

  it('should open detail modal for selected audit record', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(findRow(wrapper, 1), '查看详情')?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('alice')
    expect(wrapper.text()).toContain('任务链')
    expect(wrapper.text()).toContain('"runId": 77')
  })
  it.each([['chain_version', '任务链版本'], ['chain_node', '任务链节点'], ['chain_edge', '任务链连线'], ['chain_run', '任务链运行']])('renders canonical type %s', async (objectType, label) => {
    apiMocks.auditList.mockResolvedValue({ records: [{id: 2, objectType}], total: 1 })
    const wrapper = mountView()
    await flushPromises()
    expect(findRow(wrapper, 2).text()).not.toContain(objectType)
    expect(findRow(wrapper, 2).text()).toContain(label)
  })
  it('discards a delayed list after authorization version changes', async () => {
    let finish!: (value: unknown) => void
    apiMocks.auditList.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView(); await flushPromises()
    authMocks.authUser.value!.authorities = []
    authMocks.authUser.value!.permissionsVersion = '2'
    await flushPromises()
    finish({ records: [{ id: '77', objectType: 'chain' }], total: 1 }); await flushPromises()
    expect(wrapper.find('.audit-row').exists()).toBe(false)
    wrapper.unmount()
  })
  it('requires independent detail projection and never opens delayed revoked detail', async () => {
    let finish!: (value: unknown) => void
    apiMocks.readSchedulingAudit.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView(); await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '查看详情')!.trigger('click')
    expect(apiMocks.readSchedulingAudit).toHaveBeenCalledWith('1', false)
    authMocks.authUser.value!.permissionsVersion = '2'
    authMocks.authUser.value!.authorities = ['scheduling:audit:list']
    await flushPromises(); finish({ id: '1', detail: 'revoked-detail' }); await flushPromises()
    expect(wrapper.text()).not.toContain('revoked-detail')
    expect(findButtonByText(wrapper, '查看详情')).toBeUndefined()
    wrapper.unmount()
  })
  it('does not treat the old wildcard as a current audit projection', async () => {
    authMocks.authUser.value!.authorities = ['scheduling:*']
    const wrapper = mountView(); await flushPromises()
    expect(apiMocks.auditList).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
