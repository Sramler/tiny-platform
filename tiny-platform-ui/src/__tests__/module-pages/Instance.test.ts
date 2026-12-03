import { mount, flushPromises as flushAll, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { configureWorkflowUi, type WorkflowRequestClient } from '@tiny-platform/workflow-ui/host'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

enableAutoUnmount(afterEach)
afterEach(() => vi.restoreAllMocks())

const instanceMocks = vi.hoisted(() => ({
  getProcessInstances: vi.fn(),
  suspendInstance: vi.fn(),
  activateInstance: vi.fn(),
  cancellationPreview: vi.fn(),
  cancelInstance: vi.fn(),
  getTasks: vi.fn(),
  getHistoricInstances: vi.fn(),
}))

const confirmMock = vi.hoisted(() => vi.fn())
vi.mock('ant-design-vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('ant-design-vue')>()
  return { ...actual, Modal: { ...actual.Modal, confirm: confirmMock } }
})

const tenantMocks = vi.hoisted(() => ({
  getTenants: vi.fn(),
}))

const tenantContextMocks = vi.hoisted(() => ({
  getActiveTenantId: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  routeQuery: {} as Record<string, unknown>,
  routerReplace: vi.fn(),
  routerPush: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({
    query: routerMocks.routeQuery,
  }),
  useRouter: () => ({
    replace: routerMocks.routerReplace,
    push: routerMocks.routerPush,
  }),
}))

vi.mock('@tiny-platform/workflow-ui/api', () => ({
  instanceApi: {
    getProcessInstances: instanceMocks.getProcessInstances,
    suspendInstance: instanceMocks.suspendInstance,
    activateInstance: instanceMocks.activateInstance,
    cancellationPreview: instanceMocks.cancellationPreview,
    cancelInstance: instanceMocks.cancelInstance,
  },
  taskApi: { getTasks: instanceMocks.getTasks },
  historyApi: { getHistoricInstances: instanceMocks.getHistoricInstances, getHistoricTasks: vi.fn() },
}))

vi.mock('../../../../tiny-workflow/tiny-workflow-ui/src/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/workflow-ui/tenant-utils', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/workflow-ui/tenant-utils')>()
  return {
    ...actual,
    getActiveTenantId: tenantContextMocks.getActiveTenantId,
  }
})

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\', $event)"><slot /></button>',
})

import Instance from '@tiny-platform/workflow-ui/pages/instance'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

const principal = reactive({ id: '7', activeTenantId: '9', activeScopeType: 'TENANT' as const, permissionsVersion: 1, tokenSecurityVersion: 1 })
function mountTaskDialog() {
  return mount(Instance, { global: { stubs: {
    'a-form': PassThrough, 'a-form-item': PassThrough, 'a-input': PassThrough,
    'a-select': defineComponent({props:['value'],emits:['update:value'],template:`<select :value="value" @change="$emit('update:value', $event.target.value)"><slot /></select>`}),
    'a-select-option': defineComponent({props:['value'],template:`<option :value="value"><slot /></option>`}), 'a-button': ButtonStub,
    'a-tooltip': PassThrough, 'a-popover': PassThrough, 'a-checkbox': PassThrough,
    'a-tag': PassThrough, 'a-typography-text': PassThrough, 'a-drawer': PassThrough,
    'a-modal': defineComponent({ props: ['open', 'title'], emits: ['cancel'], template: '<section v-if="open" class="modal"><h3>{{title}}</h3><button class="close" @click="$emit(\'cancel\')">close</button><slot /></section>' }),
    'a-pagination': defineComponent({ props: ['total'], emits: ['change'], template: `<div><span class="instance-total">{{total}}</span><button class="next-instance-page" @click="$emit('change', 2)">next instances</button></div>` }),
    'a-table': defineComponent({ name: 'InstanceActionTable', props: ['dataSource', 'pagination', 'rowSelection'], emits: ['change'],
      template: `<div><template v-if="pagination"><span class="total">{{pagination.total}}</span><span class="task" v-for="row in dataSource" :key="row.id">{{row.name}}</span><button class="next-task-page" @click="$emit('change', {current:2,pageSize:10})">next</button></template><template v-else><div v-for="row in dataSource" :key="row.id"><span class="instance-id">{{row.id}}</span><slot name="bodyCell" :column="{dataIndex:'action'}" :record="row" /></div></template></div>` }),
    VueDraggable: PassThrough, PlusOutlined: PassThrough, ReloadOutlined: PassThrough,
    DeleteOutlined: PassThrough, CloseOutlined: PassThrough, PauseCircleOutlined: PassThrough,
    PlayCircleOutlined: PassThrough, PoweroffOutlined: PassThrough, SettingOutlined: PassThrough, HolderOutlined: PassThrough,
  } } })
}

const displayKeys = reactive(new Set<string>())

describe('process Instance.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    displayKeys.clear();
    ['process-instance-suspend', 'process-instance-activate', 'process-instance-delete', 'process-instance-tasks', 'process-instance-claim', 'process-instance-complete', 'process-instance-batch-suspend', 'process-instance-batch-activate', 'process-instance-batch-delete'].forEach(key => displayKeys.add(key))
    instanceMocks.suspendInstance.mockReset()
    instanceMocks.activateInstance.mockReset()
    instanceMocks.cancellationPreview.mockReset()
    instanceMocks.cancelInstance.mockReset()
    instanceMocks.getHistoricInstances.mockReset()
    instanceMocks.getHistoricInstances.mockResolvedValue({content: [], totalElements:0, number:0, size:10})
    instanceMocks.getTasks.mockReset()
    instanceMocks.getTasks.mockResolvedValue({content: [], totalElements: 0, number: 0, size: 10})
    principal.permissionsVersion = 1
    principal.tokenSecurityVersion = 1
    const request = { get: async <T>() => undefined as T, post: async <T>() => undefined as T,
      put: async <T>() => undefined as T, delete: async <T>() => undefined as T } satisfies WorkflowRequestClient
    configureWorkflowUi({ usePresentation: () => ({visible: key => displayKeys.has(key)}), request, getCurrentPrincipal: () => principal,
      getCurrentUser: async () => ({id: '7', username: 'alice'}) })
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    instanceMocks.getProcessInstances.mockReset()
    instanceMocks.getProcessInstances.mockResolvedValue({content: [], totalElements: 0, number: 0, size: 10})
    tenantMocks.getTenants.mockResolvedValue([])
    tenantContextMocks.getActiveTenantId.mockReturnValue('9')
  })

  function cancellableRow() {
    instanceMocks.getProcessInstances.mockResolvedValue({ content: [{id:'cancel-1', processDefinitionId:'d', state:'active', allowedActions:['view','delete']}], totalElements:1, number:0, size:10 })
    instanceMocks.cancellationPreview.mockResolvedValue({instanceId:'cancel-1', definitionId:'d', engineRevision:'4', requestRevision:'8', subjectId:'7', scopeType:'TENANT', scopeId:'9', authorityStamp:'a'.repeat(64), authorityUntil:new Date(Date.now()+60_000).toISOString(), businessStatus:'SUBMITTED'})
  }
  async function cancelButton(wrapper: ReturnType<typeof mountTaskDialog>) {
    await flushAll()
    const button = wrapper.findAll('button').find(value => value.text() === '删除')
    expect(button).toBeTruthy()
    await button!.trigger('click');await flushAll()
  }
  it('obtains exact cancellation preview and sends a typed immutable confirmation', async () => {
    cancellableRow()
    instanceMocks.cancelInstance.mockImplementation(async (instanceId,command) => ({...command,instanceId,definitionId:'d',subjectId:'7',scopeType:'TENANT',scopeId:'9',cause:'USER_CANCEL',businessStatus:'CANCELLED'}))
    const wrapper=mountTaskDialog();await cancelButton(wrapper)
    expect(instanceMocks.cancellationPreview).toHaveBeenCalledExactlyOnceWith('cancel-1')
    expect(instanceMocks.cancelInstance).not.toHaveBeenCalled()
    await confirmMock.mock.calls.at(-1)![0].onOk();await flushAll()
    expect(instanceMocks.cancelInstance).toHaveBeenCalledExactlyOnceWith('cancel-1',expect.objectContaining({commandId:expect.any(String),expectedDefinitionId:'d',expectedEngineRevision:'4',expectedRequestRevision:'8',expectedAuthorityStamp:'a'.repeat(64)}))
  })
  it('drops a delayed cancellation preview when strong authority changes', async () => {
    cancellableRow();let resolve!: (value: unknown) => void
    instanceMocks.cancellationPreview.mockImplementation(()=>new Promise(value=>{resolve=value}))
    const wrapper=mountTaskDialog();await cancelButton(wrapper)
    principal.tokenSecurityVersion++;await flushAll()
    resolve({instanceId:'cancel-1',definitionId:'d',engineRevision:'4',requestRevision:'8',subjectId:'7',scopeType:'TENANT',scopeId:'9',authorityStamp:'a'.repeat(64),authorityUntil:new Date(Date.now()+60_000).toISOString()});await flushAll()
    expect(confirmMock).not.toHaveBeenCalled();expect(instanceMocks.cancelInstance).not.toHaveBeenCalled()
  })
  it('refuses confirmation from another subject even inside the same scope', async () => {
    cancellableRow();instanceMocks.cancellationPreview.mockResolvedValue({instanceId:'cancel-1',definitionId:'d',engineRevision:'4',requestRevision:'8',subjectId:'8',scopeType:'TENANT',scopeId:'9',authorityStamp:'a'.repeat(64),authorityUntil:new Date(Date.now()+60_000).toISOString()})
    const wrapper=mountTaskDialog();await cancelButton(wrapper)
    expect(confirmMock).not.toHaveBeenCalled();expect(instanceMocks.cancelInstance).not.toHaveBeenCalled()
  })
  it('refuses an expired cancellation confirmation before sending a command', async () => {
    cancellableRow();const expiration=new Date(Date.now()+60_000).toISOString();instanceMocks.cancellationPreview.mockResolvedValue({instanceId:'cancel-1',definitionId:'d',engineRevision:'4',requestRevision:'8',subjectId:'7',scopeType:'TENANT',scopeId:'9',authorityStamp:'a'.repeat(64),authorityUntil:expiration})
    const wrapper=mountTaskDialog();await cancelButton(wrapper);const originalNow=Date.now();vi.spyOn(Date,'now').mockReturnValue(originalNow+120_000)
    await confirmMock.mock.calls.at(-1)![0].onOk();await flushAll();expect(instanceMocks.cancelInstance).not.toHaveBeenCalled()
  })

  it('projects independent actions and refuses a confirmation opened before authorization refresh', async () => {
    instanceMocks.getProcessInstances.mockResolvedValue({content: [
      {id:'read', processDefinitionId:'d', state:'active', allowedActions:['view']},
      {id:'active', processDefinitionId:'d', state:'active', allowedActions:['view','suspend']},
      {id:'paused', processDefinitionId:'d', state:'suspended', allowedActions:['view','activate']},
    ], totalElements:3,number:0,size:10})
    const wrapper = mountTaskDialog()
    await flushAll()
    const suspendButtons = () => wrapper.findAll('button').filter(button => button.text() === '暂停')
    expect(suspendButtons()).toHaveLength(1)
    expect(wrapper.findAll('button').filter(button => button.text() === '激活')).toHaveLength(1)
    expect(wrapper.findAll('button').filter(button => button.text() === '删除')).toHaveLength(0)
    const selection = wrapper.findComponent({name:'InstanceActionTable'}).props('rowSelection')
    expect(selection.getCheckboxProps({allowedActions:['view']}).disabled).toBe(true)
    await suspendButtons()[0]!.trigger('click')
    expect(confirmMock).toHaveBeenCalledOnce()
    const staleConfirmation = confirmMock.mock.calls[0]![0]
    principal.permissionsVersion++
    await flushAll()
    await staleConfirmation.onOk()
    expect(instanceMocks.suspendInstance).not.toHaveBeenCalled()
    vi.spyOn(Date, 'now').mockReturnValue(Date.now() + 2000)
    await suspendButtons()[0]!.trigger('click')
    await confirmMock.mock.calls[1]![0].onOk()
    await flushAll()
    expect(instanceMocks.suspendInstance).toHaveBeenCalledExactlyOnceWith('active')
    wrapper.unmount()
  })

  it('stops a batch after denial instead of issuing all mutations concurrently', async () => {
    instanceMocks.getProcessInstances.mockResolvedValue({content:['one','two','three'].map(id =>
      ({id,processDefinitionId:'d',state:'active',allowedActions:['view','suspend']})),totalElements:3,number:0,size:10})
    instanceMocks.suspendInstance.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('denied'))
    const wrapper = mountTaskDialog()
    await flushAll()
    wrapper.findComponent({name:'InstanceActionTable'}).props('rowSelection').onChange(['one','two','three'])
    await nextTick()
    await wrapper.findAll('button').find(button => button.text().startsWith('批量暂停'))!.trigger('click')
    await confirmMock.mock.calls[0]![0].onOk()
    await flushAll()
    expect(instanceMocks.suspendInstance.mock.calls.map(call => call[0])).toEqual(['one','two'])
    expect(instanceMocks.getProcessInstances).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('queries ended history with its own paged contract without tenant lookup', async () => {
    instanceMocks.getHistoricInstances.mockResolvedValue({content:[{id:'ended-1',processDefinitionId:'deleted-definition',processKey:'old',startTime:'2026-09-01T00:00:00Z',endTime:'2026-09-02T00:00:00Z',recordTenantId:'9',state:'terminated'}],totalElements:43,number:0,size:10})
    const wrapper = mountTaskDialog()
    await flushAll()
    await wrapper.find('select').setValue('completed')
    await wrapper.findAll('button').find(button => button.text() === '搜索')!.trigger('click')
    await flushAll()
    expect(instanceMocks.getHistoricInstances).toHaveBeenCalledWith({processInstanceId:undefined,processKey:undefined,ended:true,page:0,size:10})
    expect(wrapper.find('.instance-total').text()).toBe('43')
    expect(wrapper.find('.instance-id').text()).toBe('ended-1')
    expect(tenantMocks.getTenants).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('uses server instance totals and requests the selected page', async () => {
    instanceMocks.getProcessInstances.mockResolvedValueOnce({content: [{id:'inst-1', state:'active'}], totalElements: 73, number: 0, size: 10})
      .mockResolvedValueOnce({content: [{id:'inst-2', state:'active'}], totalElements: 73, number: 1, size: 10})
    const wrapper = mountTaskDialog()
    await flushAll()
    expect(wrapper.find('.instance-total').text()).toBe('73')
    await wrapper.find('.next-instance-page').trigger('click')
    await flushAll()
    expect(instanceMocks.getProcessInstances).toHaveBeenLastCalledWith({instanceId: undefined, processKey: undefined, state:'active', page:1, size:10})
    expect(wrapper.find('.instance-id').text()).toBe('inst-2')
    wrapper.unmount()
  })

  it('does not restore a late instance page after authority changes', async () => {
    let resolveOld!: (page: unknown) => void
    instanceMocks.getProcessInstances.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve }))
    const wrapper = mountTaskDialog()
    await flushAll()
    expect(instanceMocks.getProcessInstances).toHaveBeenCalledTimes(1)
    principal.permissionsVersion++
    await flushAll()
    expect(instanceMocks.getProcessInstances).toHaveBeenCalledTimes(2)
    resolveOld({content: [{id:'stale-instance', state:'active'}], totalElements:1, number:0, size:10})
    await flushAll()
    expect(wrapper.findAll('.instance-id')).toHaveLength(0)
    expect(wrapper.find('.instance-total').text()).toBe('0')
    wrapper.unmount()
  })

  it('should load data on mount and render title', async () => {
    const wrapper = mount(Instance, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class=\"table\" />' }),
          'a-tag': PassThrough,
          'a-typography-text': PassThrough,
          'a-modal': PassThrough,
          'a-drawer': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          CloseOutlined: PassThrough,
          PauseCircleOutlined: PassThrough,
          PlayCircleOutlined: PassThrough,
          PoweroffOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('流程实例列表')
    expect(instanceMocks.getProcessInstances).toHaveBeenCalledWith({instanceId: undefined, processKey: undefined, state: 'active', page: 0, size: 10})
    expect(tenantMocks.getTenants).not.toHaveBeenCalled()
    expect(routerMocks.routerReplace).toHaveBeenCalledWith({
      query: { activeTenantId: '9' },
    })
  })

  it('should preserve activeTenantId when navigating to modeling', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    const wrapper = mount(Instance, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class="table" />' }),
          'a-tag': PassThrough,
          'a-typography-text': PassThrough,
          'a-modal': PassThrough,
          'a-drawer': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          CloseOutlined: PassThrough,
          PauseCircleOutlined: PassThrough,
          PlayCircleOutlined: PassThrough,
          PoweroffOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建流程'))
    expect(createButton).toBeDefined()
    await createButton!.trigger('click')

    expect(routerMocks.routerPush).toHaveBeenCalledWith({
      path: '/modeling',
      query: { activeTenantId: '11' },
    })
  })
  it('uses the canonical task query with instance filtering and server pagination', async () => {
    instanceMocks.getProcessInstances.mockResolvedValue({content: [{id:'inst-1', name:'Process', suspended:false}], totalElements: 1, number: 0, size: 10})
    instanceMocks.getTasks.mockResolvedValueOnce({content:[{id:'t1',name:'Allowed'}],totalElements:15,number:0,size:10})
      .mockResolvedValueOnce({content:[{id:'t2',name:'Next'}],totalElements:15,number:1,size:10})
    const wrapper = mountTaskDialog()
    await flushAll()
    await wrapper.findAll('button').find((b) => b.text() === '任务')!.trigger('click')
    await flushAll()
    expect(instanceMocks.getTasks).toHaveBeenLastCalledWith({processInstanceId:'inst-1',page:0,size:10})
    expect(wrapper.find('.total').text()).toBe('15')
    await wrapper.find('.next-task-page').trigger('click')
    await flushAll()
    expect(instanceMocks.getTasks).toHaveBeenLastCalledWith({processInstanceId:'inst-1',page:1,size:10})
    expect(wrapper.find('.task').text()).toBe('Next')
    wrapper.unmount()
  })

  it('does not reopen the dialog on a late response after authority changes', async () => {
    instanceMocks.getProcessInstances.mockResolvedValue({content: [{id:'inst-1',name:'Process',suspended:false}], totalElements: 1, number: 0, size: 10})
    let finish!: (value: unknown) => void
    instanceMocks.getTasks.mockReturnValueOnce(new Promise((resolve) => {finish=resolve}))
    const wrapper = mountTaskDialog()
    await flushAll()
    await wrapper.findAll('button').find((b) => b.text() === '任务')!.trigger('click')
    await flushAll()
    expect(instanceMocks.getTasks).toHaveBeenCalledWith({processInstanceId:'inst-1',page:0,size:10})
    principal.permissionsVersion++
    await nextTick()
    finish({content:[{id:'old',name:'Stale'}],totalElements:1,number:0,size:10})
    await flushAll()
    expect(wrapper.find('.modal').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('Stale')
    wrapper.unmount()
  })

  it('does not expose instance controls from allowedActions without display selections', async () => {
    displayKeys.clear(); cancellableRow()
    const wrapper = mountTaskDialog(); await flushAll()
    expect(wrapper.findAll('button').some(button => ['删除','暂停','激活','任务'].includes(button.text()))).toBe(false)
    expect(instanceMocks.cancellationPreview).not.toHaveBeenCalled()
  })
  it('rejects a cancellation confirmation when its presentation is removed', async () => {
    cancellableRow()
    const wrapper = mountTaskDialog(); await cancelButton(wrapper)
    displayKeys.delete('process-instance-delete'); await flushAll()
    await confirmMock.mock.calls.at(-1)![0].onOk(); await flushAll()
    expect(instanceMocks.cancelInstance).not.toHaveBeenCalled()
  })

})
