import { mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, h, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
// Canvas interaction is covered separately in a real browser; this suite tests the parent page actions.
vi.mock('../../../../tiny-scheduling/tiny-scheduling-ui/src/components/ChainEditor.vue', () => ({default:{template:'<div />'}}))

const apiMocks = vi.hoisted(() => ({
  getChain: vi.fn(),
  updateChain: vi.fn(),
  triggerChain: vi.fn(),
  stopChain: vi.fn(),
  retryChain: vi.fn(),
  listChainVersions: vi.fn(),
  createChainVersion: vi.fn(),
  updateChainVersion: vi.fn(),
  getChainNodes: vi.fn(),
  createChainNode: vi.fn(),
  updateChainNode: vi.fn(),
  deleteChainNode: vi.fn(),
  getUpstreamNodes: vi.fn(),
  getDownstreamNodes: vi.fn(),
  getChainEdges: vi.fn(),
  createChainEdge: vi.fn(),
  deleteChainEdge: vi.fn(),
  taskList: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  back: vi.fn(),
  push: vi.fn(),
  replace: vi.fn(),
}))

const routeState = vi.hoisted(() => ({
  query: { id: '10' } as Record<string, string>,
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  messageInfo: vi.fn(),
  messageWarning: vi.fn(),
}))

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  getChain: apiMocks.getChain,
  updateChain: apiMocks.updateChain,
  triggerChain: apiMocks.triggerChain,
  stopChain: apiMocks.stopChain,
  retryChain: apiMocks.retryChain,
  listChainVersions: apiMocks.listChainVersions,
  createChainVersion: apiMocks.createChainVersion,
  updateChainVersion: apiMocks.updateChainVersion,
  getChainNodes: apiMocks.getChainNodes,
  createChainNode: apiMocks.createChainNode,
  updateChainNode: apiMocks.updateChainNode,
  deleteChainNode: apiMocks.deleteChainNode,
  getUpstreamNodes: apiMocks.getUpstreamNodes,
  getDownstreamNodes: apiMocks.getDownstreamNodes,
  getChainEdges: apiMocks.getChainEdges,
  createChainEdge: apiMocks.createChainEdge,
  deleteChainEdge: apiMocks.deleteChainEdge,
  taskList: apiMocks.taskList,
}))

vi.mock('vue-router', () => ({
  useRouter: () => routerMocks,
  useRoute: () => routeState,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
  }),
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: uiMocks.messageError,
    success: uiMocks.messageSuccess,
    info: uiMocks.messageInfo,
    warning: uiMocks.messageWarning,
  },
}))

import ChainDetail from '@tiny-platform/scheduling-ui/pages/ChainDetail.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="extra" /><slot name="content" /><slot name="icon" /></div>',
})

const InputStub = defineComponent({
  props: {
    value: [String, Number],
    placeholder: String,
  },
  emits: ['update:value'],
  template:
    '<input :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const TextareaStub = defineComponent({
  props: {
    value: [String, Number],
    placeholder: String,
  },
  emits: ['update:value'],
  template:
    '<textarea :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const SelectOptionStub = defineComponent({
  props: {
    value: [String, Number],
  },
  template: '<option :value="value"><slot /></option>',
})

const SelectStub = defineComponent({
  props: {
    value: [String, Number],
    placeholder: String,
    options: { type: Array, default: () => [] },
  },
  emits: ['update:value', 'change'],
  methods: {
    normalizeValue(raw: string) {
      if (raw === '') return undefined
      if (/^-?\\d+$/.test(raw)) return Number(raw)
      return raw
    },
  },
  template: `
    <select
      :value="value ?? ''"
      :data-placeholder="placeholder"
      @change="(event) => {
        const nextValue = normalizeValue(event.target.value)
        $emit('update:value', nextValue)
        $emit('change', nextValue)
      }"
    >
      <option value="">--</option>
      <option
        v-for="option in options"
        :key="String(option.value)"
        :value="option.value"
      >
        {{ option.label }}
      </option>
      <slot />
    </select>
  `,
})

const SwitchStub = defineComponent({
  props: {
    checked: Boolean,
  },
  emits: ['update:checked'],
  template:
    '<input type="checkbox" :checked="checked" @change="$emit(\'update:checked\', $event.target.checked)" />',
})

const InputNumberStub = defineComponent({
  props: {
    value: [Number, String],
  },
  emits: ['update:value'],
  template: `
    <input
      type="number"
      :value="value ?? ''"
      @input="$emit('update:value', $event.target.value === '' ? undefined : Number($event.target.value))"
    />
  `,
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
        { class: 'table-root' },
        (props.dataSource as Record<string, unknown>[]).map((record) =>
          h(
            'div',
            { class: 'table-row', 'data-id': String(record.id ?? '') },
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

const PopconfirmStub = defineComponent({
  props: {
    disabled: Boolean,
  },
  emits: ['confirm'],
  template: '<div class="popconfirm" @click="!disabled && $emit(\'confirm\')"><slot name="title" /><slot /></div>',
})

const TooltipStub = defineComponent({
  props: {
    title: String,
  },
  template: '<div class="tooltip"><span v-if="title" class="tooltip-title">{{ title }}</span><slot /></div>',
})

async function flushPromises() {
  for (let index = 0; index < 6; index += 1) {
    await Promise.resolve()
  }
  await nextTick()
}

function buildChainResponse(overrides: Record<string, unknown> = {}) {
  return {
    id: '10', revision:'0',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    code: 'sales-report',
    name: 'Sales Report',
    description: 'Daily sales report',
    enabled: true,
    currentVersionId: 5,
    hasRunningRun: true,
    hasRetryableRun: true,
    cronExpression: '0 0 2 * * ?',
    cronTimezone: 'Asia/Shanghai',
    createdAt: '2026-03-10 10:00:00',
    ...overrides,
  }
}

function mountView() {
  return mount(ChainDetail, {
    global: {
      stubs: {
        ChainEditor: true,
        'a-page-header': PassThrough,
        'a-space': PassThrough,
        'a-tooltip': TooltipStub,
        'a-button': ButtonStub,
        'a-popconfirm': PopconfirmStub,
        'a-tabs': PassThrough,
        'a-tab-pane': PassThrough,
        'a-card': PassThrough,
        'a-descriptions': PassThrough,
        'a-descriptions-item': PassThrough,
        'a-tag': PassThrough,
        'a-table': TableStub,
        'a-select': SelectStub,
        'a-select-option': SelectOptionStub,
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-input': InputStub,
        'a-input-group': PassThrough,
        'a-textarea': TextareaStub,
        'a-input-number': InputNumberStub,
        'a-switch': SwitchStub,
        'a-modal': defineComponent({
          props: ['open', 'title'],
          emits: ['ok', 'cancel'],
          template:
            '<div v-if="open" class="modal" :data-title="title"><slot /><button class="modal-ok" @click="$emit(\'ok\')">确定</button><button class="modal-cancel" @click="$emit(\'cancel\')">取消</button></div>',
        }),
        CronDesigner: defineComponent({ template: '<div class="cron-designer" />' }),
        PlusOutlined: defineComponent({ template: '<span>+</span>' }),
      },
    },
  })
}

function findButtonByText(wrapper: ReturnType<typeof mountView>, text: string) {
  return wrapper.findAll('button').find((button) => button.text().includes(text))
}

function createSessionPrincipal(permissions: string[]) {
  return { authorities: permissions }
}

describe('ChainDetail.vue', () => {
  beforeEach(() => {
    configureSchedulingTestHost(() => authMocks.authUser.value)
    vi.clearAllMocks()
    authMocks.authUser.value = {
      ...createSessionPrincipal(['scheduling:console:view', 'scheduling:console:config', 'scheduling:chain:execute','scheduling:chain:read','scheduling:chain:edit','scheduling:chain:activate']),
    }
    routeState.query = { id: '10', activeTenantId: '9' }
    apiMocks.getChain.mockResolvedValue(buildChainResponse())
    apiMocks.listChainVersions.mockResolvedValue([
      { id: 5, versionNo: 1, status: 'ACTIVE', createdAt: '2026-03-10 10:00:00' },
    ])
    apiMocks.getChainNodes.mockResolvedValue([{ id: 11, nodeCode: 'extract', name: 'Extract', taskId: 2 }])
    apiMocks.getChainEdges.mockResolvedValue([{ id: 21, fromNodeCode: 'extract', toNodeCode: 'merge' }])
    apiMocks.taskList.mockResolvedValue({
      records: [{ id: 2, code: 'extract-task', name: 'Extract Task' }],
    })
    apiMocks.triggerChain.mockResolvedValue(undefined)
    apiMocks.stopChain.mockResolvedValue(undefined)
    apiMocks.retryChain.mockResolvedValue(undefined)
  })

  it('should load chain detail and execute chain-level actions', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.getChain).toHaveBeenCalledWith('10')

    await findButtonByText(wrapper, '运行历史')?.trigger('click')
    await findButtonByText(wrapper, '触发执行')?.trigger('click')
    await flushPromises()
    await findButtonByText(wrapper, '停止 CHAIN')?.trigger('click')
    await flushPromises()
    await findButtonByText(wrapper, '重试最近失败运行')?.trigger('click')
    await flushPromises()

    expect(routerMocks.push).toHaveBeenCalledWith({
      path: '/scheduling/chain/history',
      query: { chainId: '10', activeTenantId: '9' },
    })
    expect(apiMocks.triggerChain).toHaveBeenCalledWith('10')
    expect(apiMocks.stopChain).not.toHaveBeenCalled()
    expect(apiMocks.retryChain).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('生效')
  })

  it('should preserve activeTenantId when redirecting back to chain list without chain id', async () => {
    routeState.query = { activeTenantId: '9' }

    mountView()
    await flushPromises()

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/scheduling/chain',
      query: { activeTenantId: '9' },
    })
  })

  it('should disable chain-level actions with explicit reasons when chain is not runnable', async () => {
    apiMocks.getChain.mockResolvedValue(
      buildChainResponse({
        code: 'draft-only',
        name: 'Draft Only',
        currentVersionId: null,
        hasRunningRun: false,
        hasRetryableRun: false,
      }),
    )

    const wrapper = mountView()
    await flushPromises()

    const triggerButton = findButtonByText(wrapper, '触发执行')
    const stopButton = findButtonByText(wrapper, '停止 CHAIN')
    const retryButton = findButtonByText(wrapper, '重试最近失败运行')

    expect(triggerButton?.attributes('disabled')).toBeDefined()
    expect(stopButton).toBeUndefined()
    expect(retryButton).toBeUndefined()
    expect(wrapper.text()).toContain('请先创建并激活版本')
    expect(wrapper.text()).toContain('未生效')
    expect(wrapper.text()).toContain('无 ACTIVE 版本，Cron 不会生效')
  })

  it('should edit chain and handle pause-resume flow', async () => {
    apiMocks.getChain
      .mockResolvedValueOnce(buildChainResponse())
      .mockResolvedValueOnce(buildChainResponse())
      .mockResolvedValueOnce(buildChainResponse({ enabled: false, hasRunningRun: false }))
      .mockResolvedValueOnce(buildChainResponse({ enabled: false, hasRunningRun: false }))
      .mockResolvedValueOnce(buildChainResponse({ enabled: true, hasRunningRun: false }))
      .mockResolvedValueOnce(buildChainResponse({ enabled: true, hasRunningRun: false }))
      .mockResolvedValueOnce(
        buildChainResponse({
          enabled: true,
          hasRunningRun: false,
          code: 'sales-report-v2',
          name: 'Sales Report V2',
          cronTimezone: 'UTC',
        }),
      )
    apiMocks.updateChain.mockResolvedValue(undefined)

    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(wrapper, '暂停 CHAIN')?.trigger('click')
    await flushPromises()
    expect(apiMocks.updateChain).toHaveBeenLastCalledWith('10',expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({enabled:false})}))

    await wrapper.get('input[aria-label="自动执行授权截止"]').setValue(new Date(Date.now() - new Date().getTimezoneOffset() * 60000 + 3600000).toISOString().slice(0,16))
    await findButtonByText(wrapper, '恢复 CHAIN')?.trigger('click')
    await flushPromises()
    expect(apiMocks.updateChain).toHaveBeenLastCalledWith('10',expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({enabled:true})}))

    await findButtonByText(wrapper, '编辑')?.trigger('click')
    await flushPromises()

    const codeInput = wrapper.find('input[placeholder="请输入编码"]')
    const nameInputs = wrapper.findAll('input[placeholder="请输入名称"]')
    const chainNameInput = nameInputs[0]!
    const timezoneSelect = wrapper.find('select[data-placeholder="可选，默认使用系统时区"]')
    const switches = wrapper.findAll('input[type="checkbox"]')

    await codeInput.setValue('sales-report-v2')
    await chainNameInput.setValue('Sales Report V2')
    await timezoneSelect.setValue('UTC')
    await switches[0]?.setValue(false)
    await switches[1]?.setValue(false)
    await wrapper.find('.modal[data-title="编辑 CHAIN"] .modal-ok').trigger('click')
    await flushPromises()

    expect(apiMocks.updateChain).toHaveBeenCalledWith(
      '10',
      expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({
        code: 'sales-report-v2',
        name: 'Sales Report V2',
        cronTimezone: 'UTC',
        enabled: false,
      })}),
    )
  })

  it('does not expose retired partial version, node or edge forms', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(apiMocks.listChainVersions).not.toHaveBeenCalled()
    expect(apiMocks.getChainNodes).not.toHaveBeenCalled()
    expect(apiMocks.getChainEdges).not.toHaveBeenCalled()
    for (const label of ['添加节点', '添加依赖', '新建版本']) {
      expect(findButtonByText(wrapper, label)).toBeUndefined()
    }
  })

  it('should redirect back to chain list when route has no chain id', async () => {
    routeState.query = {}

    mountView()
    await flushPromises()

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/scheduling/chain',
      query: {},
    })
    expect(uiMocks.messageWarning).toHaveBeenCalled()
    expect(apiMocks.getChain).not.toHaveBeenCalled()
  })
})
