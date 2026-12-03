import { mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, h, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('../../../../tiny-scheduling/tiny-scheduling-ui/src/components/ChainDiagram.vue', () => ({default:{template:'<div />'}}))

const apiMocks = vi.hoisted(() => ({
  chainList: vi.fn(),
  getChainRuns: vi.fn(),
  getChainRun: vi.fn(),
  getChainRunNodes: vi.fn(),
  getChainNodes: vi.fn(),
  getChainEdges: vi.fn().mockResolvedValue([]),
  getChainVersion: vi.fn(),
  getChainRunNode: vi.fn(),
  getExecutionLog: vi.fn(),
  getTaskInstanceLog: vi.fn(),
  getChainStats: vi.fn(),
  stopChainRun: vi.fn(),
  getChainRunControl: vi.fn().mockResolvedValue({ version: '0', phase: 'NONE', inheritedPause: false, activeExecutions: 0 }),
  submitChainRunControl: vi.fn(),
  retryChainRun: vi.fn(),
  triggerChainRunNode: vi.fn(),
  retryChainRunNode: vi.fn(),
  pauseChainRunNode: vi.fn(),
  resumeChainRunNode: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const routeState = vi.hoisted(() => ({
  path: '/scheduling/chain/history',
  query: { chainId: '10' } as Record<string, string>,
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  messageInfo: vi.fn(),
  messageWarning: vi.fn(),
}))

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  chainList: apiMocks.chainList,
  getChainRuns: apiMocks.getChainRuns,
  getChainRun: apiMocks.getChainRun,
  getChainRunNodes: apiMocks.getChainRunNodes,
  getChainNodes: apiMocks.getChainNodes,
  getChainEdges: apiMocks.getChainEdges,
  getChainVersion: apiMocks.getChainVersion,
  getChainRunNode: apiMocks.getChainRunNode,
  getExecutionLog: apiMocks.getExecutionLog,
  getTaskInstanceLog: apiMocks.getTaskInstanceLog,
  getChainStats: apiMocks.getChainStats,
  stopChainRun: apiMocks.stopChainRun,
  getChainRunControl: apiMocks.getChainRunControl,
  submitChainRunControl: apiMocks.submitChainRunControl,
  retryChainRun: apiMocks.retryChainRun,
  triggerChainRunNode: apiMocks.triggerChainRunNode,
  retryChainRunNode: apiMocks.retryChainRunNode,
  pauseChainRunNode: apiMocks.pauseChainRunNode,
  resumeChainRunNode: apiMocks.resumeChainRunNode,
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

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  throttle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: uiMocks.messageError,
    success: uiMocks.messageSuccess,
    info: uiMocks.messageInfo,
    warning: uiMocks.messageWarning,
  },
}))

import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import ChainHistory from '@tiny-platform/scheduling-ui/pages/ChainHistory.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="content" /><slot name="icon" /></div>',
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
  template: '<div class="popconfirm" @click="!disabled && $emit(\'confirm\')"><slot /></div>',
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

function mountView() {
  return mount(ChainHistory, {
    global: {
      stubs: {
        ChainDiagram: {props:['nodes','readonly','states'],emits:['select'],template:'<button class="run-diagram-stub" @click="$emit(\'select\', nodes[0])">选择画布节点</button>'},
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-select': PassThrough,
        'a-select-option': PassThrough,
        'a-input': PassThrough,
        'a-range-picker': PassThrough,
        'a-alert': defineComponent({
          props: {
            message: { type: String, default: '' },
            description: { type: String, default: '' },
          },
          template: '<div class="a-alert-stub">{{ message }}{{ description }}</div>',
        }),
        'a-button': ButtonStub,
        'a-tooltip': TooltipStub,
        'a-card': PassThrough,
        'a-row': PassThrough,
        'a-col': PassThrough,
        'a-statistic': PassThrough,
        'a-table': TableStub,
        'a-popconfirm': PopconfirmStub,
        'a-modal': defineComponent({
          props: ['open'],
          template: '<div v-if="open" class="modal"><slot /></div>',
        }),
        'a-space': PassThrough,
        'a-spin': PassThrough,
        'a-alert': PassThrough,
        'a-tag': PassThrough,
        'a-typography-text': PassThrough,
        'a-descriptions': PassThrough,
        'a-descriptions-item': PassThrough,
        ReloadOutlined: defineComponent({ template: '<span>↻</span>' }),
      },
    },
  })
}

function findRow(wrapper: ReturnType<typeof mountView>, id: number) {
  return wrapper.get(`.table-row[data-id="${id}"]`)
}

function findButtonByText(wrapper: ReturnType<typeof mountView> | ReturnType<typeof findRow>, text: string) {
  return wrapper.findAll('button').find((button) => button.text().includes(text))
}

function createSessionPrincipal(authorities: string[]) {
  return { authorities, activeScopeType: 'TENANT', activeScopeId: '9', activeTenantId: '9', id: '7' }
}

describe('ChainHistory.vue', () => {
  it('does not expose or execute unselected presentation actions despite business permissions', async () => {
    configureSchedulingTestHost(() => authMocks.authUser.value, () => false)
    const wrapper = mountView()
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    await state.handleView({id: 101, chainId: 10})
    await state.handleViewNodes({id: 101, chainId: 10})
    expect(apiMocks.getChainRun).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('discards old chain options after switching away and back before the read finishes', async () => {
    authMocks.authUser = ref(authMocks.authUser.value) as any
    const original = authMocks.authUser.value
    let finish!: (value: unknown) => void
    apiMocks.chainList.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    authMocks.authUser.value = {...original, permissionsVersion: 'different-scope'}
    authMocks.authUser.value = original
    finish({records: [{id: 10, name: '旧任务链'}], total: 1})
    await flushPromises()
    expect((wrapper.vm as any).$.setupState.chainOptions).toEqual([])
    wrapper.unmount()
  })

  it('loads chain filter options within the backend page budget', async () => {
    apiMocks.chainList.mockImplementation(async ({current, pageSize}) => ({
      records: Array.from({length: pageSize}, (_, index) => ({
        id: (current - 1) * pageSize + index + 1,
        name: '任务链',
      })),
      total: 600,
    }))
    const wrapper = mountView()
    await flushPromises()
    expect(apiMocks.chainList.mock.calls.map(([params]) => params)).toEqual([
      {current: 1, pageSize: 200},
      {current: 2, pageSize: 200},
      {current: 3, pageSize: 200},
    ])
    expect((wrapper.vm as any).$.setupState.chainOptions).toHaveLength(500)
    wrapper.unmount()
  })

  beforeEach(() => {
    configureSchedulingTestHost(() => authMocks.authUser.value)
    vi.clearAllMocks()
    authMocks.authUser.value = {
      ...createSessionPrincipal(['scheduling:chain:stop','scheduling:chain:retry','scheduling:node:trigger','scheduling:node:retry','scheduling:node:pause','scheduling:node:resume']),
    }
    routeState.path = '/scheduling/chain/history'
    routeState.query = { chainId: '10', activeTenantId: '9' }
    apiMocks.chainList.mockResolvedValue({
      records: [{ id: 10, code: 'etl', name: 'ETL' }],
      total: 1,
    })
    apiMocks.getChainRuns.mockResolvedValue({
      records: [
        { id: 101, runNo: 'run-101', chainVersionId: 5, status: 'RUNNING', triggerType: 'MANUAL', triggeredBy: 'alice' },
        { id: 102, runNo: 'run-102', chainVersionId: 5, status: 'SUCCESS', triggerType: 'MANUAL', triggeredBy: 'alice' },
        { id: 103, runNo: 'run-103', chainVersionId: 5, status: 'FAILED', triggerType: 'RETRY', triggeredBy: 'alice' },
      ],
      total: 3,
    })
    apiMocks.getChainStats.mockResolvedValue({
      total: 3,
      success: 1,
      failed: 1,
      avgDurationMs: 1000,
      p95DurationMs: 1500,
      p99DurationMs: 1800,
    })
    apiMocks.stopChainRun.mockResolvedValue(undefined)
    apiMocks.retryChainRun.mockResolvedValue(undefined)
    apiMocks.getChainRunNodes.mockResolvedValue([
      { id: 201, chainVersionId: 5, nodeCode: 'extract', status: 'PENDING', taskId: 1, attemptNo: 1 },
      { id: 202, chainVersionId: 5, nodeCode: 'transform', status: 'PAUSED', taskId: 2, attemptNo: 1 },
      { id: 203, chainVersionId: 5, nodeCode: 'load', status: 'FAILED', taskId: 3, attemptNo: 1 },
    ])
    apiMocks.getChainVersion.mockResolvedValue({definition:'{}',edges:[],nodes:[
      { id: 11, nodeCode: 'extract' },
      { id: 12, nodeCode: 'transform' },
      { id: 13, nodeCode: 'load' },
    ]})
    apiMocks.triggerChainRunNode.mockResolvedValue(undefined)
    apiMocks.pauseChainRunNode.mockResolvedValue(undefined)
    apiMocks.resumeChainRunNode.mockResolvedValue(undefined)
    apiMocks.retryChainRunNode.mockResolvedValue(undefined)
    apiMocks.getChainRun.mockResolvedValue({ id: 101 })
    apiMocks.getChainRunNode.mockResolvedValue({ id: 201 })
    apiMocks.getExecutionLog.mockResolvedValue({ events: [
      { event: 'EXECUTION_STARTED', traceId: '0123456789abcdef0123456789abcdef' },
      { event: 'COMPLETED', traceId: 'fedcba9876543210fedcba9876543210' },
    ] })
    apiMocks.getTaskInstanceLog.mockResolvedValue('ok')
  })

  it('opens an inline read-only snapshot and shows the selected node without navigating', async () => {
    const wrapper=mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper,101),'节点运行状态')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[aria-label="节点运行状态"]').exists()).toBe(true)
    expect(wrapper.find('.run-controls').exists()).toBe(false)
    expect(wrapper.find('[aria-label="节点运行状态"]').text()).not.toContain('刷新状态')
    expect(apiMocks.getChainVersion).toHaveBeenCalledWith('10',5)
    expect(wrapper.findComponent('.run-diagram-stub').props('readonly')).toBe(true)
    await wrapper.find('.run-diagram-stub').trigger('click')
    await flushPromises()
    expect(wrapper.find('[aria-label="节点运行详情"]').text()).toContain('extract')
    expect(apiMocks.getExecutionLog).toHaveBeenCalledWith('201', 1)
    expect(wrapper.find('[aria-label="节点运行详情"]').text()).toContain('执行 Trace ID：0123456789abcdef0123456789abcdef')
    expect(wrapper.find('[aria-label="节点运行详情"]').text()).toContain('完成确认 Trace ID：fedcba9876543210fedcba9876543210')
    const queryBeforeClose = { ...routeState.query }
    await wrapper.get('[aria-label="关闭节点运行状态"]').trigger('click')
    expect(wrapper.find('[aria-label="节点运行状态"]').exists()).toBe(false)
    expect(wrapper.find('.content-card').isVisible()).toBe(true)
    expect(routeState.query).toEqual(queryBeforeClose)
    expect(routerMocks.push).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not mislabel a completion trace as the SSH execution trace', async () => {
    apiMocks.getExecutionLog.mockResolvedValue({ events: [
      { event: 'SUBMITTING', traceId: null },
      { event: 'SUCCESS', traceId: null },
      { event: 'COMPLETED', traceId: 'd295fd4010bb782260417e1ffddd7338' },
    ] })
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 101), '节点运行状态')!.trigger('click')
    await flushPromises()
    await wrapper.find('.run-diagram-stub').trigger('click')
    await flushPromises()
    const inspector = wrapper.find('[aria-label="节点运行详情"]').text()
    expect(inspector).toContain('执行 Trace ID：未记录（历史执行无法补生成）')
    expect(inspector).toContain('完成确认 Trace ID：d295fd4010bb782260417e1ffddd7338')
    wrapper.unmount()
  })

  it('discards an in-flight control status when the authorization context changes', async () => {
    authMocks.authUser = ref({ ...createSessionPrincipal(['scheduling:run-control:read']), id: 7, permissionsVersion: 'first' }) as any
    let resolve!: (value: unknown) => void
    apiMocks.getChainRunControl.mockImplementationOnce(() => new Promise(done => { resolve = done }))
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 101), '暂停／恢复')!.trigger('click')
    await flushPromises()
    authMocks.authUser.value = { ...createSessionPrincipal([]), id: 7, permissionsVersion: 'revoked' }
    await flushPromises()
    resolve({ version: '12', phase: 'PAUSING', inheritedPause: false, activeExecutions: 2, runStatus: 'RUNNING' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('活动执行：2')
    expect(wrapper.find('.table-row[data-id="101"]').exists()).toBe(false)
    expect(apiMocks.submitChainRunControl).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('uses only platform control authorities and passes platform scope to the API', async () => {
    authMocks.authUser.value = {...createSessionPrincipal(['platform:scheduling:run-control:read']),activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null}
    routeState.path = '/platform/scheduling/history'
    const wrapper = mountView()
    await flushPromises()
    const state = wrapper.vm.$.setupState as any
    expect(state.canReadRunControl).toBe(true)
    await state.openRunControl({id:'101',chainId:'10'})
    expect(apiMocks.getChainRunControl).toHaveBeenCalledWith('10','101','PLATFORM')
    authMocks.authUser.value = {...authMocks.authUser.value,authorities:['scheduling:run-control:read']}
    await flushPromises()
    expect(state.canReadRunControl).toBe(false)
    wrapper.unmount()
  })

  it('shows durable drain state without claiming running work is paused', async () => {
    authMocks.authUser.value = createSessionPrincipal(['scheduling:run-control:read', 'scheduling:run-control:pause'])
    apiMocks.getChainRunControl.mockResolvedValueOnce({ version: '12', phase: 'PAUSING', inheritedPause: false, activeExecutions: 2, runStatus: 'RUNNING' })
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 101), '暂停／恢复')!.trigger('click')
    await flushPromises()
    expect(apiMocks.getChainRunControl).toHaveBeenCalledWith('10', '101', 'TENANT')
    expect(wrapper.find('.modal').text()).toContain('排空中')
    expect(wrapper.find('.modal').text()).toContain('活动执行：2')
    expect(findButtonByText(wrapper, '恢复推进')!.attributes('disabled')).toBeDefined()
    expect(apiMocks.submitChainRunControl).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('opens node execution in unified logs and preserves tenant scope', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 101), '节点运行状态')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 201), '查看日志')!.trigger('click')
    await flushPromises()
    expect(routerMocks.push).toHaveBeenCalledWith({ path: '/scheduling/log', query: expect.objectContaining({ activeTenantId: '9', chainId: '10', instanceId: '201', attempt: 1 }) })
    expect(apiMocks.getTaskInstanceLog).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('should show chain history without a persistent explanatory notice', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).not.toContain('任务链运行历史说明')
    expect(wrapper.text()).not.toContain('活动组织/部门')
    expect(wrapper.text()).toContain('任务链运行历史列表')
    expect(wrapper.text()).not.toMatch(/\bCHAIN\b/)
    expect(wrapper.html()).toContain('请选择任务链')
  })

  it('should not refetch runs when active scope changes (contract: no active-scope listener)', async () => {
    const wrapper = mountView()
    await flushPromises()
    const callCount = apiMocks.getChainRuns.mock.calls.length
    expect(callCount).toBeGreaterThan(0)
    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT, { detail: {} }))
    await flushPromises()
    expect(apiMocks.getChainRuns.mock.calls.length).toBe(callCount)
  })

  it('should search all chains without selection and operate on the row chain', async () => {
    routeState.query = {}
    apiMocks.getChainRuns.mockResolvedValue({records:[{id:101,chainId:23,status:'RUNNING'}],total:1})
    const wrapper = mountView()
    await flushPromises()
    expect(apiMocks.getChainRuns).toHaveBeenCalledWith(undefined,expect.objectContaining({current:1}))
    await findButtonByText(wrapper, '搜索')!.trigger('click')
    await flushPromises()
    expect(routerMocks.replace).toHaveBeenCalledWith(expect.objectContaining({query:expect.objectContaining({chainId:undefined})}))
    expect(findRow(wrapper,101).exists()).toBe(true)
    await findRow(wrapper,101).findAll('.popconfirm')[0]?.trigger('click')
    await flushPromises()
    expect(apiMocks.stopChainRun).toHaveBeenCalledWith(23,101)
    wrapper.unmount()
  })

  it('should load CHAIN runs from route and execute run-level stop/retry flow', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.getChainRuns).toHaveBeenCalledWith(
      '10',
      expect.objectContaining({
        current: 1,
        pageSize: 10,
      }),
    )
    expect(apiMocks.getChainStats).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('运行统计')
    expect(wrapper.text()).not.toContain('P95 耗时')
    expect(findRow(wrapper, 101).text()).toContain('可停止')
    expect(findRow(wrapper, 103).text()).toContain('可重试')

    await findRow(wrapper, 101).findAll('.popconfirm')[0]?.trigger('click')
    await flushPromises()
    await findRow(wrapper, 103).findAll('.popconfirm')[1]?.trigger('click')
    await flushPromises()

    expect(apiMocks.stopChainRun).toHaveBeenCalledWith('10', 101)
    expect(apiMocks.retryChainRun).toHaveBeenCalledWith('10', 103)
  })

  it('should disable ineligible run actions with explicit reasons', async () => {
    const wrapper = mountView()
    await flushPromises()

    const successRow = findRow(wrapper, 102)
    const stopButton = findButtonByText(successRow, '停止本次')
    const retryButton = findButtonByText(successRow, '重试本次')

    expect(stopButton?.attributes('disabled')).toBeDefined()
    expect(retryButton?.attributes('disabled')).toBeDefined()
    expect(successRow.text()).toContain('仅 RUNNING 的运行实例支持停止')
    expect(successRow.text()).toContain('仅失败或部分失败的运行实例支持重试')
  })

  it('should preserve activeTenantId when resetting filters', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(wrapper, '重置')?.trigger('click')
    await flushPromises()

    expect(routerMocks.replace).toHaveBeenCalledWith({
      path: '/scheduling/chain/history',
      query: { activeTenantId: '9' },
    })
  })

  it('drops a delayed graph body after authority context changes', async () => {
    authMocks.authUser=ref({...createSessionPrincipal(['scheduling:chain:stop','scheduling:chain:retry','scheduling:node:trigger','scheduling:node:retry','scheduling:node:pause','scheduling:node:resume']),id:7,permissionsVersion:'first'}) as any
    let resolve!:(value:unknown)=>void
    apiMocks.getChainVersion.mockImplementationOnce(()=>new Promise(done=>{resolve=done}))
    const wrapper=mountView();await flushPromises();await findButtonByText(findRow(wrapper,101),'节点运行状态')!.trigger('click');await flushPromises()
    authMocks.authUser.value={...createSessionPrincipal([]),id:7,permissionsVersion:'revoked'};await flushPromises()
    resolve({definition:'{}',nodes:[{id:'9007199254740993',nodeCode:'secret-old-body'}],edges:[]});await flushPromises()
    expect(wrapper.text()).not.toContain('secret-old-body');expect(wrapper.find('[aria-label="节点运行详情"]').exists()).toBe(false);wrapper.unmount()
  })

  it('should map chain nodes and execute run-level node actions', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(findRow(wrapper, 101), '节点运行状态')?.trigger('click')
    await flushPromises()

    expect(apiMocks.getChainRunNodes).toHaveBeenCalledWith('10', 101)
    expect(apiMocks.getChainVersion).toHaveBeenCalledWith('10', 5)

    await findButtonByText(findRow(wrapper, 201), '触发本节点')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 201), '暂停本节点')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 202), '恢复本节点')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 203), '重试本节点')?.trigger('click')
    await flushPromises()

    expect(apiMocks.triggerChainRunNode).toHaveBeenCalledWith('10', 101, 11)
    expect(apiMocks.pauseChainRunNode).toHaveBeenCalledWith('10', 101, 11)
    expect(apiMocks.resumeChainRunNode).toHaveBeenCalledWith('10', 101, 12)
    expect(apiMocks.retryChainRunNode).toHaveBeenCalledWith('10', 101, 13)
  })
})
