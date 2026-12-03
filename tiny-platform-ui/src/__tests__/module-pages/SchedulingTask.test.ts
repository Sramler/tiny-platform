import { mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, h, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const logRouter = vi.hoisted(()=>({push:vi.fn()}))
vi.mock('vue-router',()=>({useRoute:()=>({path:'/platform/scheduling/task',query:{}}),useRouter:()=>logRouter}))

const apiMocks = vi.hoisted(() => ({
  taskList: vi.fn(),
  createTask: vi.fn(),
  updateTask: vi.fn(),
  deleteTask: vi.fn(),
  getTask: vi.fn(),
  taskTypeList: vi.fn(),
  getExecutors: vi.fn(),
  triggerTask: vi.fn(),
  listTaskRuns: vi.fn(),
  getTaskInstanceLog: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  messageWarning: vi.fn(),
}))

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  taskList: apiMocks.taskList,
  createTask: apiMocks.createTask,
  updateTask: apiMocks.updateTask,
  deleteTask: apiMocks.deleteTask,
  getTask: apiMocks.getTask,
  taskTypeList: apiMocks.taskTypeList,
  getExecutors: apiMocks.getExecutors,
  triggerTask: apiMocks.triggerTask,
  listTaskRuns: apiMocks.listTaskRuns,
  getTaskInstanceLog: apiMocks.getTaskInstanceLog,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  throttle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
  }),
}))

vi.mock('ant-design-vue', async (importOriginal) => ({
  ...await importOriginal<typeof import('ant-design-vue')>(),
  message: {
    error: uiMocks.messageError,
    success: uiMocks.messageSuccess,
    warning: uiMocks.messageWarning,
  },
}))

import Task from '@tiny-platform/scheduling-ui/pages/Task.vue'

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
  props: { value: [String, Number], placeholder: String },
  emits: ['update:value', 'change'],
  template:
    '<input :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', Number($event.target.value) || $event.target.value); $emit(\'change\', Number($event.target.value) || $event.target.value)" />',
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
            { class: 'task-row', 'data-id': String(record.id ?? '') },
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

const PaginationStub = defineComponent({
  props: {
    current: Number,
    pageSize: Number,
    total: Number,
  },
  emits: ['change', 'showSizeChange', 'update:current'],
  template: '<div class="pagination-stub"><slot /></div>',
})

const FormStub = defineComponent({
  setup(_, { slots, expose }) {
    expose({
      validate: vi.fn().mockResolvedValue(undefined),
    })
    return () => h('div', slots.default?.())
  },
})

async function flushPromises() {
  for (let index = 0; index < 6; index += 1) {
    await Promise.resolve()
  }
  await nextTick()
}

function mountView() {
  return mount(Task, {
    global: {
      stubs: {
        'a-form': FormStub,
        'a-form-item': PassThrough,
        'a-divider': PassThrough,
        'a-alert': PassThrough,
        TaskTypeCatalog: defineComponent({ template: '<div>CapabilityCatalogStub</div>' }),
        'a-input': InputStub,
        'a-input-number': defineComponent({
          props: ['value', 'placeholder'],
          emits: ['update:value'],
          template: '<input type="number" :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value === \'\' ? null : Number($event.target.value))" />',
        }),
        'a-textarea': InputStub,
        'a-select': SelectStub,
        'a-select-option': PassThrough,
        'a-switch': defineComponent({
          props: ['checked', 'disabled'], emits: ['update:checked'],
          template: '<input type="checkbox" :checked="checked" :disabled="disabled" @change="$emit(\'update:checked\', $event.target.checked)" />',
        }),
        'a-button': ButtonStub,
        'a-tooltip': PassThrough,
        'a-popconfirm': defineComponent({
          props: ['title'],
          emits: ['confirm'],
          template: '<div @click="$emit(\'confirm\')"><slot /></div>',
        }),
        'a-table': TableStub,
        'a-pagination': PaginationStub,
        'a-modal': defineComponent({
          props: ['open', 'title', 'footer'],
          emits: ['ok', 'cancel', 'update:open'],
          template:
            '<div v-if="open"><slot /><button class="modal-ok" @click="$emit(\'ok\')">确定</button><button class="modal-cancel" @click="$emit(\'cancel\')">取消</button></div>',
        }),
        'a-space': PassThrough,
        'a-tag': PassThrough,
        'a-descriptions': PassThrough,
        'a-descriptions-item': PassThrough,
        PlusOutlined: defineComponent({ template: '<span>+</span>' }),
        ReloadOutlined: defineComponent({ template: '<span>↻</span>' }),
      },
    },
  })
}

function findRow(wrapper: ReturnType<typeof mountView>, id: number) {
  return wrapper.get(`.task-row[data-id="${id}"]`)
}

function findButtonByText(wrapper: ReturnType<typeof mountView> | ReturnType<typeof findRow>, text: string) {
  return wrapper.findAll('button').find((button) => button.text().includes(text))
}

function createSessionPrincipal(permissions: string[]) {
  return {id:'7',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1', authorities: permissions }
}

describe('Task.vue', () => {
  it('does not expose or execute unselected presentation actions despite business permissions', async () => {
    configureSchedulingTestHost(() => authMocks.authUser.value, () => false)
    const wrapper = mountView()
    await flushPromises()
    const state = (wrapper.vm as any).$.setupState
    await state.handleEdit({id: 101, chainId: 10})
    await state.handleRuns({id: 101, chainId: 10})
    expect(apiMocks.getTask).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('requires an independent task read action even for legacy wildcard holders', async () => {
    authMocks.authUser.value = createSessionPrincipal(['scheduling:*'])
    const wrapper = mountView()
    await flushPromises()
    expect(findButtonByText(findRow(wrapper, 1), '查看')).toBeUndefined()
    expect(findButtonByText(findRow(wrapper, 1), '编辑')).toBeUndefined()
    expect(apiMocks.getTask).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('clears private rows and discards detail after authorization changes', async () => {
    let finish!: (value: unknown) => void
    apiMocks.getTask.mockImplementationOnce(() => new Promise(resolve => {finish = resolve}))
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '查看')!.trigger('click')
    apiMocks.taskList.mockResolvedValue({records:[],total:0})
    authMocks.authUser.value = {...authMocks.authUser.value,permissionsVersion:'2',authorities:[]}
    await flushPromises()
    finish({id:'1',name:'stale-private-detail',params:'secret-payload'})
    await flushPromises()
    expect(wrapper.text()).not.toContain('stale-private-detail')
    expect(wrapper.text()).not.toContain('secret-payload')
    expect(wrapper.findAll('.task-row')).toHaveLength(0)
    wrapper.unmount()
  })
  it('does not reopen an old edit after the user starts a new task', async () => {
    let finish!: (value: unknown) => void
    apiMocks.getTask.mockImplementationOnce(() => new Promise(resolve => {finish=resolve}))
    const wrapper=mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper,1),'编辑')!.trigger('click')
    await findButtonByText(wrapper,'新建')!.trigger('click')
    await flushPromises()
    finish({id:'1',name:'obsolete-edit',executor:'loggingTaskExecutor',params:'private-old-params'})
    await flushPromises()
    const state=(wrapper.vm as any).$.setupState
    expect(state.formData.id).toBeUndefined()
    expect(state.formData.name).toBe('')
    expect(state.formData.params).toBe('')
    wrapper.unmount()
  })
  it('defaults to NONE with automatic scheduling off and exposes an independent switch', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await flushPromises()
    expect((wrapper.get('input[aria-label="调度类型"]').element as HTMLInputElement).value).toBe('NONE')
    expect((wrapper.get('input[aria-label="启用自动调度"]').element as HTMLInputElement).checked).toBe(false)
    expect(wrapper.get('input[aria-label="调度过期策略"]').attributes('disabled')).toBeDefined()
    await wrapper.get('input[aria-label="调度类型"]').setValue('FIX_RATE')
    await wrapper.get('input[aria-label="启用自动调度"]').setValue(true)
    expect(wrapper.get('input[aria-label="调度过期策略"]').attributes('disabled')).toBeUndefined()
    await wrapper.get('input[aria-label="调度类型"]').setValue('NONE')
    expect((wrapper.get('input[aria-label="启用自动调度"]').element as HTMLInputElement).checked).toBe(false)
    expect(wrapper.get('input[aria-label="启用自动调度"]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('input[aria-label="调度表达式"]').exists()).toBe(false)
  })
  it('submits schedule, misfire and safe cover configuration through the actual form', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '编辑')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="调度类型"]').setValue('FIX_RATE')
    await wrapper.get('input[aria-label="启用自动调度"]').setValue(true)
    await wrapper.get('input[aria-label="调度表达式"]').setValue('10')
    await wrapper.get('input[aria-label="调度过期策略"]').setValue('FIRE_ONCE_NOW')
    expect(wrapper.find('input[aria-label="并发策略"]').exists()).toBe(false)
    await wrapper.get('input[aria-label="阻塞处理策略"]').setValue('COVER')
    await wrapper.get('input[aria-label="自动执行授权截止"]').setValue(new Date(Date.now() - new Date().getTimezoneOffset() * 60000 + 3600000).toISOString().slice(0,16))
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask).toHaveBeenCalledWith('1', expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({
      scheduleType: 'FIX_RATE', autoScheduleEnabled: true, scheduleConfig: '10', misfireStrategy: 'FIRE_ONCE_NOW',
      blockStrategy: 'COVER',
    })}))
  })
  it('converts legacy configuration explicitly through the single blocking selector', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '编辑')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[message*="保存后将按所选阻塞策略"]').exists()).toBe(true)
    await wrapper.get('input[aria-label="阻塞处理策略"]').setValue('DISCARD')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask).toHaveBeenCalledWith('1', expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({ blockStrategy: 'DISCARD' })}))
    expect(apiMocks.updateTask.mock.calls[0][1].definition).not.toHaveProperty('concurrencyPolicy')
    await findButtonByText(findRow(wrapper, 1), '编辑')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="阻塞处理策略"]').setValue('WAIT')
    await wrapper.get('input[aria-label="重试间隔"]').setValue('15')
    await wrapper.get('input[aria-label="路由策略"]').setValue('ROUND')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask).toHaveBeenCalledWith('1', expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({ blockStrategy: 'WAIT', retryPolicy: '{"delaySec":15}', routeStrategy: 'ROUND' })}))
  })
  it('groups supported execution fields under the two-column advanced configuration', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('高级配置')
    expect(wrapper.text()).not.toContain('高级执行策略')
    const advanced = wrapper.get('.task-advanced-fields')
    expect(advanced.element.children.length).toBe(7)
    expect(wrapper.get('input[aria-label="路由策略"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('子任务ID')
  })
  it('switches to registered Shell scripts and persists the content-pinned identifier', async () => {
    const script = `shell:approved:${'a'.repeat(64)}`
    apiMocks.getExecutors.mockResolvedValue([{id:'loggingTaskExecutor',mode:'BEAN',resultMode:'SYNC',queryable:false,cancellable:false}, {id:script,mode:'SHELL',resultMode:'SYNC',queryable:false,cancellable:false}])
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="运行模式"]').setValue('SHELL')
    await wrapper.get('input[placeholder="请选择白名单脚本"]').setValue(script)
    const names = wrapper.findAll('input[placeholder="请输入名称"]')
    await names[names.length - 1]!.setValue('白名单测试')
    await wrapper.get('input[placeholder="请输入任务编码"]').setValue('approved-script')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.createTask).toHaveBeenCalledWith(expect.objectContaining({commandId:expect.any(String),definition:expect.objectContaining({ executor: script })}))
    expect(wrapper.find('textarea[placeholder="请输入脚本源码"]').exists()).toBe(false)
  })
  it('shows the registered HTTP callback contract without offering unsupported result combinations', async () => {
    apiMocks.getExecutors.mockResolvedValue([{id:'http:report',mode:'HTTP',resultMode:'CALLBACK',queryable:true,cancellable:false}])
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="运行模式"]').setValue('HTTP')
    await wrapper.get('input[placeholder="请选择执行器"]').setValue('http:report')
    expect(wrapper.text()).toContain('异步回调')
    expect(wrapper.text()).toContain('远端取消：不支持')
  })

  it('clears the editor on same-version authority changes and ignores the older catalogue', async () => {
    let finishOld!: (value: any[]) => void
    apiMocks.getExecutors.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
    const wrapper = mountView()
    await nextTick()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    expect(wrapper.find('.modal-ok').exists()).toBe(true)
    apiMocks.getExecutors.mockResolvedValue([{id:'current',mode:'HTTP',resultMode:'CALLBACK',queryable:true,cancellable:false}])
    authMocks.authUser.value = {...authMocks.authUser.value, authorities:['platform:scheduling:task:create','platform:scheduling:executor:list']}
    await flushPromises()
    expect(wrapper.find('.modal-ok').exists()).toBe(false)
    finishOld([{id:'stale',mode:'HTTP',resultMode:'SYNC',queryable:false,cancellable:true}])
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await wrapper.get('input[aria-label="运行模式"]').setValue('HTTP')
    await wrapper.get('input[placeholder="请选择执行器"]').setValue('current')
    expect(wrapper.text()).toContain('异步回调')
    expect(wrapper.text()).toContain('远端取消：不支持')
    wrapper.unmount()
  })

  it('does not save a Shell task when no registered script is selected', async () => {
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="运行模式"]').setValue('SHELL')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.createTask).not.toHaveBeenCalled()
  })
  it('只读用户跳转统一调度日志并带上任务筛选，但不显示执行按钮', async () => {
    authMocks.authUser.value = createSessionPrincipal(['scheduling:console:view'])
    const wrapper = mountView()
    await flushPromises()
    expect(findButtonByText(findRow(wrapper, 1), '执行一次')).toBeUndefined()
    await findButtonByText(findRow(wrapper, 1), '执行记录')!.trigger('click')
    await flushPromises()
    expect(logRouter.push).toHaveBeenCalledWith({path:'/platform/scheduling/task',query:{panel:'logs',taskId:'1'}})
    expect(apiMocks.triggerTask).not.toHaveBeenCalled()
  })

  it('retains the command UUID for unchanged retries and replaces it after editing', async () => {
    apiMocks.updateTask.mockRejectedValueOnce(new Error('temporary')).mockRejectedValueOnce(new Error('temporary'))
    const wrapper=mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper,1),'编辑')!.trigger('click')
    await flushPromises()
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask).toHaveBeenCalledTimes(2)
    const first=apiMocks.updateTask.mock.calls[0][1]
    expect(apiMocks.updateTask.mock.calls[1][1]).toEqual(first)
    expect(first.expectedRevision).toBe('0')
    expect(first.definition).not.toHaveProperty('createdBy')
    expect(first.definition).not.toHaveProperty('typeId')
    await wrapper.get('input[placeholder="请输入负责人（可选）"]').setValue('new owner')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask.mock.calls[2][1].commandId).not.toBe(first.commandId)
    wrapper.unmount()
  })
  it('discards a successful write response after the authorization context changes', async () => {
    let finish!: (value: unknown) => void
    apiMocks.updateTask.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
    const wrapper=mountView()
    await flushPromises()
    await findButtonByText(findRow(wrapper,1),'编辑')!.trigger('click')
    await flushPromises()
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTask).toHaveBeenCalledTimes(1)
    authMocks.authUser.value={...authMocks.authUser.value,permissionsVersion:'2',authorities:[]}
    await flushPromises()
    finish({id:'1',revision:'1'})
    await flushPromises()
    expect(uiMocks.messageSuccess).not.toHaveBeenCalled()
    expect(wrapper.find('.modal-ok').exists()).toBe(false)
    wrapper.unmount()
  })

  it('does not grant automatic scheduling activation from task creation alone', async () => {
    authMocks.authUser.value=createSessionPrincipal(['platform:scheduling:task:create'])
    const wrapper=mountView()
    await flushPromises()
    await findButtonByText(wrapper,'新建')!.trigger('click')
    await flushPromises()
    await wrapper.get('input[aria-label="调度类型"]').setValue('FIX_RATE')
    expect(wrapper.get('input[aria-label="启用自动调度"]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  beforeEach(() => {
    authMocks.authUser = ref<Record<string, unknown> | null>(null)
    configureSchedulingTestHost(() => authMocks.authUser.value)
    vi.clearAllMocks()
    apiMocks.getExecutors.mockResolvedValue([{id:'loggingTaskExecutor',mode:'BEAN',resultMode:'SYNC',queryable:false,cancellable:false}])
    apiMocks.triggerTask.mockResolvedValue({ id: 91, status: 'PENDING' })
    apiMocks.listTaskRuns.mockResolvedValue({ content: [{ id: 91, status: 'SUCCESS' }], totalElements: 1 })
    apiMocks.getTaskInstanceLog.mockResolvedValue('DONE')
    authMocks.authUser.value = {
      ...createSessionPrincipal(['platform:scheduling:task:create','platform:scheduling:task:edit','platform:scheduling:task:delete','platform:scheduling:task:activate','platform:scheduling:task:read']),
    }
    apiMocks.taskTypeList.mockResolvedValue({
      records: [{ id: 2, name: '统计任务', paramSchema: '', executor: 'statExecutor', defaultTimeoutSec: 120, defaultMaxRetry: 3 }],
      total: 1,
    })
    apiMocks.taskList.mockResolvedValue({
      records: [
        {
          id: 1, revision:'0',
          code: 'daily-stat',
          name: 'Daily Stat',
          owner: '原负责人',
          typeId: 2,
          executor: 'loggingTaskExecutor',
          timeoutSec: 60,
          maxRetry: 1,
          concurrencyPolicy: 'PARALLEL',
          enabled: true,
        },
      ],
      total: 1,
    })
    apiMocks.getTask.mockResolvedValue({
      id: 1, revision:'0',
      executor:'loggingTaskExecutor',owner:'原负责人',timeoutSec:60,maxRetry:1,concurrencyPolicy:'PARALLEL',
      code: 'daily-stat',
      name: 'Daily Stat',
      typeId: 2,
      params: '{"day":"2026-03-10"}',
      retryPolicy: '{"delaySec":60}',
      enabled: true,
    })
    apiMocks.createTask.mockResolvedValue({ id: 2 })
    apiMocks.updateTask.mockResolvedValue({ id: 1 })
    apiMocks.deleteTask.mockResolvedValue(undefined)
  })

  it('should load task list and task types on mount', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.getExecutors).toHaveBeenCalled()
    expect(apiMocks.taskTypeList).not.toHaveBeenCalled()
    expect(apiMocks.taskList).toHaveBeenCalledWith(
      expect.objectContaining({
        current: 1,
        pageSize: 10,
      }),
    )
    expect(findRow(wrapper, 1).text()).toContain('启用')
  })

  it('should not expose a separate task type prerequisite', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(findButtonByText(wrapper, '执行能力配置')).toBeUndefined()
    expect(wrapper.find('input[placeholder="请选择任务类型"]').exists()).toBe(false)
  })

  it('should hide capability configuration and deny task creation for viewers', async () => {
    authMocks.authUser.value = createSessionPrincipal(['scheduling:console:view'])
    const wrapper = mountView()
    await flushPromises()
    expect(findButtonByText(wrapper, '执行能力配置')).toBeUndefined()
    await findButtonByText(wrapper, '新建')?.trigger('click')
    expect(wrapper.find('.modal-ok').exists()).toBe(false)
    expect(apiMocks.createTask).not.toHaveBeenCalled()
  })

  it('should reject missing required parameters and invalid capability schemas', async () => {
    const capability = { id: 2, name: 'Schema task', paramSchema: '{"type":"object","required":["day"]}' }
    apiMocks.taskTypeList.mockResolvedValue({ records: [capability], total: 1 })
    const wrapper = mountView()
    await flushPromises()
    await findButtonByText(wrapper, '新建')?.trigger('click')
    const state = (wrapper.vm as any).$.setupState
    state.formData.paramSchema = capability.paramSchema
    await expect(state.validateParamsBySchema({}, '')).rejects.toThrow()
    await expect(state.validateParamsBySchema({}, '{"day":"2026-09-10"}')).resolves.toBeUndefined()
    state.formData.paramSchema = 'invalid-json'
    await expect(state.validateParamsBySchema({}, '{}')).rejects.toThrow('Schema 无效')
  })

  it('should update task with trimmed payload', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(findRow(wrapper, 1), '编辑')?.trigger('click')
    await flushPromises()

    const inputs = wrapper.findAll('input')
    const codeInput = inputs.find((input) => input.attributes('placeholder')?.includes('任务编码'))
    const nameInput = inputs.find((input) => input.attributes('placeholder') === '请输入名称')

    await codeInput?.setValue('  updated-task  ')
    await nameInput?.setValue('  Updated Task  ')
    const ownerInput = wrapper.get('input[placeholder="请输入负责人（可选）"]')
    expect((ownerInput.element as HTMLInputElement).value).toBe('原负责人')
    await ownerInput.setValue('  业务负责人  ')
    await flushPromises()

    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()

    expect(apiMocks.updateTask).toHaveBeenCalledWith('1', expect.objectContaining({commandId:expect.any(String),expectedRevision:'0',definition:expect.objectContaining({
        code: 'updated-task',
        owner: '业务负责人',
        executor: 'loggingTaskExecutor',
        timeoutSec: 60,
        maxRetry: 1,
      })}))
  })

  it('should open detail and call delete for row actions', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(findRow(wrapper, 1), '查看')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '删除')?.trigger('click')
    await flushPromises()

    expect(apiMocks.getTask).toHaveBeenCalledWith(1)
    expect(apiMocks.deleteTask).toHaveBeenCalledWith('1',{commandId:expect.any(String),expectedRevision:'0'})
    expect(wrapper.text()).toContain('"day": "2026-03-10"')
  })

  it('should validate task type selection and create task successfully', async () => {
    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(wrapper, '新建')?.trigger('click')
    await flushPromises()

    const inputs = wrapper.findAll('input')
    const nameInput = inputs.filter((input) => input.attributes('placeholder') === '请输入名称')[1]
    await nameInput?.setValue('  New Task  ')
    await wrapper.get('input[placeholder="请输入任务编码"]').setValue('new-task')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('请选择已注册的执行器')
    expect(apiMocks.createTask).not.toHaveBeenCalled()

    await wrapper.get('input[placeholder="请选择执行器"]').setValue('loggingTaskExecutor')
    await wrapper.get('.modal-ok').trigger('click')
    await flushPromises()

    expect(apiMocks.createTask).toHaveBeenCalledWith(expect.objectContaining({commandId:expect.any(String),definition:expect.objectContaining({
        executor: 'loggingTaskExecutor',
        name: 'New Task',
        code: 'new-task',
        blockStrategy: 'WAIT',
        maxRetry: 0,
      })}))
  })

  it('should reset filters refresh data and change table page', async () => {
    const wrapper = mountView()
    await flushPromises()
    apiMocks.taskList.mockClear()

    const inputs = wrapper.findAll('input')
    await inputs[0]?.setValue('code-a')
    await inputs[1]?.setValue('name-a')
    const queryTypeInput = wrapper.findAll('input').find((input) => input.attributes('placeholder') === '请选择任务类型')
    await queryTypeInput?.setValue('2')

    await findButtonByText(wrapper, '重置')?.trigger('click')
    await flushPromises()
    expect(apiMocks.taskList).toHaveBeenCalledWith(expect.objectContaining({ code: '', name: '' }))

    apiMocks.taskList.mockClear()
    await wrapper.find('.action-icon').trigger('click')
    await flushPromises()
    expect(apiMocks.taskList).toHaveBeenCalled()

    apiMocks.taskList.mockClear()
    const pagination = wrapper.findComponent(PaginationStub)
    pagination.vm.$emit('change', 2, 10)
    await flushPromises()
    expect(apiMocks.taskList).toHaveBeenCalledWith(expect.objectContaining({ current: 2, pageSize: 10 }))

    apiMocks.taskList.mockClear()
    pagination.vm.$emit('showSizeChange', 2, 20)
    await flushPromises()
    expect(apiMocks.taskList).toHaveBeenCalledWith(expect.objectContaining({ current: 1, pageSize: 20 }))
  })

  it('should report view and delete errors from row actions', async () => {
    apiMocks.getTask.mockRejectedValueOnce(new Error('view failed'))
    apiMocks.deleteTask.mockRejectedValueOnce(new Error('delete failed'))

    const wrapper = mountView()
    await flushPromises()

    await findButtonByText(findRow(wrapper, 1), '查看')?.trigger('click')
    await flushPromises()
    await findButtonByText(findRow(wrapper, 1), '删除')?.trigger('click')
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('view failed')
    expect(uiMocks.messageError).toHaveBeenCalledWith('delete failed')
  })
})
