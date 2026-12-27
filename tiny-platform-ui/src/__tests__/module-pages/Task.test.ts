import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureWorkflowUi, type WorkflowRequestClient } from '@tiny-platform/workflow-ui/host'

const taskMocks = vi.hoisted(() => ({
  getTasks: vi.fn(),
  claimTask: vi.fn(),
  completeTask: vi.fn(),
}))

const userMocks = vi.hoisted(() => ({
  getCurrentUser: vi.fn(),
}))

const tenantMocks = vi.hoisted(() => ({
  getActiveTenantId: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  routeQuery: {} as Record<string, unknown>,
  routerReplace: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({
    query: routerMocks.routeQuery,
  }),
  useRouter: () => ({
    replace: routerMocks.routerReplace,
  }),
}))

vi.mock('@tiny-platform/workflow-ui/api', () => ({
  taskApi: taskMocks,
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  getCurrentUser: userMocks.getCurrentUser,
}))

vi.mock('@tiny-platform/workflow-ui/tenant-utils', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/workflow-ui/tenant-utils')>()
  return {
    ...actual,
    getActiveTenantId: tenantMocks.getActiveTenantId,
  }
})

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const FormStub = defineComponent({
  name: 'TaskFormStub',
  emits: ['finish'],
  template: '<form @submit.prevent="$emit(\'finish\')"><slot /></form>',
})
const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\')"><slot /></button>',
})

import TaskView from '@tiny-platform/workflow-ui/pages/task'

function mountTaskPage(inbox = false) {
  return mount(TaskView, { props: { inbox }, global: { stubs: {
    'a-form': FormStub, 'a-form-item': PassThrough, 'a-input': PassThrough,
    'a-select': PassThrough, 'a-select-option': PassThrough, 'a-button': ButtonStub,
    'a-tooltip': PassThrough, 'a-tag': PassThrough, 'a-modal': PassThrough,
    'a-table': defineComponent({ name: 'TaskActionTable', props: ['dataSource', 'rowSelection'], template: `<div class="tasks"><div v-for="row in dataSource" :key="row.id"><span class="task-name">{{ row.name }}</span><input type="checkbox" :disabled="rowSelection.getCheckboxProps(row).disabled" /><slot name="bodyCell" :column="{key:'action'}" :record="row" /></div></div>` }),
    'a-pagination': defineComponent({ props: ['total'], emits: ['change'], template: '<div><span class="total">{{ total }}</span><button class="next-page" @click="$emit(\'change\', 2)">next</button></div>' }),
    PlusOutlined: PassThrough, ReloadOutlined: PassThrough, CloseOutlined: PassThrough,
    UserAddOutlined: PassThrough, CheckCircleOutlined: PassThrough,
  } } })
}

const displayKeys = reactive(new Set<string>())

describe('process task.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    displayKeys.clear();
    ['process-task-claim', 'process-task-complete', 'process-task-batch-claim', 'process-task-batch-complete'].forEach(key => displayKeys.add(key))
    taskMocks.getTasks.mockReset()
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    tenantMocks.getActiveTenantId.mockReturnValue('9')
    userMocks.getCurrentUser.mockResolvedValue({ id: '7', username: 'alice', activeTenantId: 9 })
    taskMocks.getTasks.mockResolvedValue({ content: [], totalElements: 0, number: 0, size: 10 })
    const request = {
      get: async <T>() => undefined as T,
      post: async <T>() => undefined as T,
      put: async <T>() => undefined as T,
      delete: async <T>() => undefined as T,
    } satisfies WorkflowRequestClient
    configureWorkflowUi({ usePresentation: () => ({visible: key => displayKeys.has(key)}),
      request,
      getCurrentPrincipal: () => ({ username: 'alice', userId: '7' }),
      getCurrentUser: userMocks.getCurrentUser,
      syncTenantContextFromClaims: vi.fn(),
    })
    vi.spyOn(window, 'open').mockImplementation(() => null)
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
  })

  it('queries the inbox by view instead of an assignee heuristic', async () => {
    const wrapper = mountTaskPage(true)
    await flushPromises()
    // 收件箱不再靠 assignee/status 推断行集，视图是唯一口径；默认落在混合待办。
    expect(taskMocks.getTasks).toHaveBeenCalledWith(expect.objectContaining({
      view: 'mixed',
      assignee: undefined,
      status: undefined,
    }))
    expect(wrapper.text()).toContain('我的待办')
    wrapper.unmount()
  })

  it('opens the decision form before completing an inbox task', async () => {
    taskMocks.getTasks.mockResolvedValueOnce({
      content: [{
        id: 'assigned-review', name: '单据审核', assignee: '7',
        processInstanceId: 'instance-1', createTime: '', allowedActions: ['view', 'complete'],
      }],
      totalElements: 1, number: 0, size: 10,
    })
    const wrapper = mountTaskPage(true)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '办理')!.trigger('click')
    // Decision values are the domain Transition names, not ad-hoc UI words.
    expect(wrapper.html()).toContain('value="APPROVE"')
    expect(wrapper.html()).toContain('value="RETURN"')
    expect(wrapper.html()).not.toContain('value="returned"')
    expect(wrapper.text()).toContain('同意')
    expect(wrapper.text()).toContain('退回')
    expect(wrapper.text()).not.toContain('assigned-review')
    expect(taskMocks.completeTask).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('renders the decisions the process definition publishes instead of a built-in pair', async () => {
    taskMocks.getTasks.mockResolvedValueOnce({
      content: [{
        id: 'declared-review', name: '会签单据', assignee: '7', processDefinitionKey: 'custom_flow',
        processInstanceId: 'instance-1', createTime: '', allowedActions: ['view', 'complete'],
        allowedDecisions: ['SIGN', 'VETO'],
      }],
      totalElements: 1, number: 0, size: 10,
    })
    const wrapper = mountTaskPage(true)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '办理')!.trigger('click')
    const html = wrapper.html()
    expect(html).toContain('value="SIGN"')
    expect(html).toContain('value="VETO"')
    expect(html).not.toContain('value="APPROVE"')
    // A value without a registered label shows the raw value, never an empty option.
    expect(wrapper.text()).toContain('SIGN')
    await wrapper.findAll('form').at(-1)!.trigger('submit')
    await flushPromises()
    expect(taskMocks.completeTask).toHaveBeenCalledWith(expect.objectContaining({
      variables: expect.objectContaining({ result: 'SIGN' }),
    }))
    wrapper.unmount()
  })

  it('closes a stale inbox form and refreshes when another reviewer completed the task', async () => {
    taskMocks.getTasks.mockResolvedValueOnce({
      content: [{ id: 'shared-review', name: '共享审批单据', allowedActions: ['view', 'complete'] }],
      totalElements: 1, number: 0, size: 10,
    })
    taskMocks.completeTask.mockRejectedValueOnce({
      response: { status: 409, data: { code: 'WORKFLOW_TASK_ENDED' } },
    })
    const wrapper = mountTaskPage(true)
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '办理')!.trigger('click')
    await wrapper.findAll('form').at(-1)!.trigger('submit')
    await flushPromises()
    expect(taskMocks.completeTask).toHaveBeenCalledTimes(1)
    expect(taskMocks.getTasks).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).not.toContain('共享审批单据')
    expect(wrapper.text()).not.toContain('办理意见')
    wrapper.unmount()
  })

  it('uses independent server actions rather than assignee heuristics and clears them on refresh', async () => {
    const base = { processInstanceId: 'instance-1', createTime: '', assignee: '' }
    taskMocks.getTasks.mockResolvedValueOnce({ content: [
      { ...base, id: 'read', name: 'Read only', allowedActions: ['view'] },
      { ...base, id: 'claim', name: 'Can claim', allowedActions: ['view', 'claim'] },
      { ...base, id: 'complete', name: 'Can complete', assignee: '7', allowedActions: ['view', 'complete'] },
    ], totalElements: 3, number: 0, size: 10 }).mockResolvedValue({ content: [
      { ...base, id: 'claim', name: 'Revoked', allowedActions: ['view'] },
    ], totalElements: 1, number: 0, size: 10 })
    const wrapper = mountTaskPage()
    await flushPromises()
    const claims = wrapper.findAll('button').filter(button => button.text() === '领取')
    expect(claims).toHaveLength(1)
    expect(wrapper.findAll('button').filter(button => button.text() === '完成')).toHaveLength(1)
    expect(wrapper.findAll<HTMLInputElement>('input[type="checkbox"]').map(input => input.element.disabled)).toEqual([true, false, false])
    await claims[0]!.trigger('click')
    await flushPromises()
    expect(taskMocks.claimTask).toHaveBeenCalledExactlyOnceWith('claim')
    expect(wrapper.findAll('button').filter(button => ['领取', '完成'].includes(button.text()))).toHaveLength(0)
    expect(wrapper.get<HTMLInputElement>('input[type="checkbox"]').element.disabled).toBe(true)
    wrapper.unmount()
  })

  it('stops a selected-task sequence on denial and refreshes without replaying succeeded writes', async () => {
    const tasks = ['one', 'two', 'three'].map(id => ({ id, name: id, allowedActions: ['view', 'claim'] }))
    taskMocks.getTasks.mockResolvedValue({ content: tasks, totalElements: 3, number: 0, size: 10 })
    taskMocks.claimTask.mockReset()
    taskMocks.claimTask.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('denied'))
    const wrapper = mountTaskPage()
    await flushPromises()
    wrapper.findComponent({ name: 'TaskActionTable' }).props('rowSelection').onChange(['one', 'two', 'three'])
    await nextTick()
    await wrapper.findAll('button').find(button => button.text().startsWith('批量领取'))!.trigger('click')
    await flushPromises()
    expect(taskMocks.claimTask.mock.calls.map(call => call[0])).toEqual(['one', 'two'])
    expect(taskMocks.getTasks).toHaveBeenCalledTimes(2)
    expect(wrapper.findComponent({ name: 'TaskActionTable' }).props('rowSelection').selectedRowKeys).toEqual([])
    wrapper.unmount()
  })

  it('should fetch policy-filtered tasks without a separate user lookup', async () => {
    const wrapper = mount(TaskView, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class=\"table\" />' }),
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          CloseOutlined: PassThrough,
          UserAddOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('任务列表')
    expect(userMocks.getCurrentUser).not.toHaveBeenCalled()
    expect(taskMocks.getTasks).toHaveBeenCalledWith(expect.objectContaining({ page: 0, size: 10 }))
  })

  it('should honor activeTenantId route query on first load', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    mount(TaskView, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class=\"table\" />' }),
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          CloseOutlined: PassThrough,
          UserAddOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(taskMocks.getTasks).toHaveBeenCalledWith(expect.objectContaining({ page: 0, size: 10 }))
    expect(routerMocks.routerReplace).not.toHaveBeenCalled()
  })

  it('should preserve activeTenantId when opening modeling page', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    const wrapper = mount(TaskView, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class="table" />' }),
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          CloseOutlined: PassThrough,
          UserAddOutlined: PassThrough,
          CheckCircleOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建流程'))
    expect(createButton).toBeDefined()
    await createButton!.trigger('click')

    expect(window.open).toHaveBeenCalledWith('/process/modeling?activeTenantId=11', '_blank')
  })
  it('uses server total and requests the selected page without client-side slicing', async () => {
    taskMocks.getTasks.mockResolvedValueOnce({ content: [{ id: 't1', name: 'First' }], totalElements: 25, number: 0, size: 10 })
      .mockResolvedValueOnce({ content: [{ id: 't2', name: 'Second' }], totalElements: 25, number: 1, size: 10 })
    const wrapper = mountTaskPage()
    await flushPromises()
    expect(wrapper.find('.total').text()).toBe('25')
    expect(wrapper.find('.task-name').text()).toBe('First')
    await wrapper.find('.next-page').trigger('click')
    await flushPromises()
    expect(taskMocks.getTasks).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1, size: 10 }))
    expect(wrapper.find('.task-name').text()).toBe('Second')
    wrapper.unmount()
  })

  it('does not restore an older response after a new search', async () => {
    let resolveOld!: (value: unknown) => void
    taskMocks.getTasks.mockReturnValueOnce(new Promise((resolve) => { resolveOld = resolve }))
      .mockResolvedValueOnce({ content: [{ id: 'new', name: 'Current' }], totalElements: 1, number: 0, size: 10 })
    const wrapper = mountTaskPage()
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text() === '搜索')!.trigger('click')
    await flushPromises()
    resolveOld({ content: [{ id: 'old', name: 'Stale' }], totalElements: 99, number: 0, size: 10 })
    await flushPromises()
    expect(wrapper.find('.task-name').text()).toBe('Current')
    expect(wrapper.find('.total').text()).toBe('1')
    wrapper.unmount()
  })

  it('does not expose task mutations from allowedActions without a display selection', async () => {
    displayKeys.clear()
    taskMocks.getTasks.mockResolvedValue({ content: [{ id: 'x', name: 'Task', allowedActions: ['view','claim','complete'] }], totalElements: 1, number: 0, size: 10 })
    const wrapper = mountTaskPage(); await flushPromises()
    expect(wrapper.findAll('button').some(button => ['领取','完成'].includes(button.text()))).toBe(false)
    expect(wrapper.findAll('button').some(button => button.text().startsWith('批量'))).toBe(false)
    expect(wrapper.get<HTMLInputElement>('input[type="checkbox"]').element.disabled).toBe(true)
    expect(taskMocks.claimTask).not.toHaveBeenCalled()
    expect(taskMocks.completeTask).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
