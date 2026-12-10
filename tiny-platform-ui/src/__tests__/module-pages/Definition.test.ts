import { mount, shallowMount } from '@vue/test-utils'
import { configureWorkflowUi, type WorkflowRequestClient } from '@tiny-platform/workflow-ui/host'
import { Modal } from 'ant-design-vue'
import { defineComponent, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const processMocks = vi.hoisted(() => ({
  getProcessDefinitions: vi.fn(),
  deleteProcessDefinition: vi.fn(),
  deleteDeployment: vi.fn(),
}))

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
  processApi: { getProcessDefinitions: processMocks.getProcessDefinitions, deleteProcessDefinition: processMocks.deleteProcessDefinition },
  deploymentApi: { deleteDeployment: processMocks.deleteDeployment, getDeployments: vi.fn() },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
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
  template: '<button @click="$emit(\'click\')"><slot /></button>',
})

import Definition from '@tiny-platform/workflow-ui/pages/definition'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

const definitionStubs = {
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
  'a-badge': PassThrough,
  VueDraggable: PassThrough,
  PlusOutlined: PassThrough,
  ReloadOutlined: PassThrough,
  DeleteOutlined: PassThrough,
  CloseOutlined: PassThrough,
  PoweroffOutlined: PassThrough,
  SettingOutlined: PassThrough,
  HolderOutlined: PassThrough,
}

const presentationState = reactive({enabled:true})
const principal = reactive({id: '7', activeTenantId: '9', activeScopeType: 'TENANT', permissionsVersion: 1})

describe('process Definition.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    presentationState.enabled=true
    principal.permissionsVersion = 1
    principal.activeScopeType = 'TENANT'
    const request = { get: async <T>() => undefined as T, post: async <T>() => undefined as T,
      put: async <T>() => undefined as T, delete: async <T>() => undefined as T } satisfies WorkflowRequestClient
    configureWorkflowUi({ usePresentation: () => ({visible: () => presentationState.enabled}), request, getCurrentPrincipal: () => principal,
      getCurrentUser: async () => ({id: '7', username: 'alice'}) })
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    processMocks.getProcessDefinitions.mockResolvedValue({ content: [], totalElements: 0, number: 0, size: 10 })
    processMocks.deleteProcessDefinition.mockResolvedValue({})
    tenantMocks.getTenants.mockResolvedValue([])
    tenantContextMocks.getActiveTenantId.mockReturnValue('9')
  })

  it('does not open delete confirmation without display selection even when row allows delete', async () => {
    processMocks.getProcessDefinitions.mockResolvedValue({content:[{id:'d',allowedActions:['view','delete']}],totalElements:1,number:0,size:10})
    presentationState.enabled=false
    const wrapper=shallowMount(Definition)
    await flushPromises()
    const confirm=vi.spyOn(Modal,'confirm').mockImplementation(()=>({destroy:vi.fn(),update:vi.fn()}) as any)
    const state=wrapper.vm as unknown as {handleDelete:(row:unknown)=>void}
    state.handleDelete({id:'d',allowedActions:['view','delete']})
    expect(confirm).not.toHaveBeenCalled()
    expect(processMocks.deleteProcessDefinition).not.toHaveBeenCalled()
    confirm.mockRestore();wrapper.unmount()
  })

  it('never offers or submits tenant definition deletion from a platform principal', async () => {
    principal.activeScopeType = 'PLATFORM'
    const wrapper = shallowMount(Definition)
    await flushPromises()
    const state = wrapper.vm.$.setupState as any
    state.tableData = [{id:'definition-1',allowedActions:['delete']}]
    expect(state.hasDefinitionAction(state.tableData[0], 'delete')).toBe(false)
    state.confirmDefinitionDelete(['definition-1'])
    await flushPromises()
    expect(processMocks.deleteProcessDefinition).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('keeps server totals and discards responses from the previous authority version', async () => {
    let finishOld!: (page: unknown) => void
    processMocks.getProcessDefinitions.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
    const wrapper = shallowMount(Definition)
    await flushPromises()
    principal.permissionsVersion++
    await flushPromises()
    finishOld({content: [{id: 'stale'}], totalElements: 99, number: 0, size: 10})
    await flushPromises()
    const state = wrapper.vm.$.setupState as { tableData: unknown[]; pagination: {total: number}; handlePageChange: (page: number) => void }
    expect(state.tableData).toEqual([])
    expect(state.pagination.total).toBe(0)
    processMocks.getProcessDefinitions.mockResolvedValueOnce({content: [{id:'visible'}], totalElements: 21, number: 1, size: 10})
    state.handlePageChange(2)
    await flushPromises()
    expect(processMocks.getProcessDefinitions).toHaveBeenLastCalledWith({ name: undefined, processKey: undefined, page: 1, size: 10 })
    expect(state.pagination.total).toBe(21)
    wrapper.unmount()
  })

  it('deletes the selected definition rather than its shared deployment', async () => {
    const confirmation = vi.spyOn(Modal, 'confirm').mockReturnValue({ destroy: vi.fn(), update: vi.fn() })
    processMocks.getProcessDefinitions.mockResolvedValue({content:[{id:'definition-1',deploymentId:'shared-deployment',name:'Review',allowedActions:['view','delete']}],totalElements:1,number:0,size:10})
    const wrapper = shallowMount(Definition)
    await flushPromises()
    const handlers = wrapper.vm.$.setupState as { handleDelete: (record: unknown) => void }
    handlers.handleDelete({ id: 'definition-1', deploymentId: 'shared-deployment', name: 'Review' })
    const options = confirmation.mock.calls[0]![0]
    await options.onOk?.()
    expect(processMocks.deleteProcessDefinition).toHaveBeenCalledWith('definition-1')
    expect(processMocks.deleteDeployment).not.toHaveBeenCalled()
    wrapper.unmount()
    confirmation.mockRestore()
  })

  it('refuses read-only deletion and a confirmation retained across authority refresh', async () => {
    const confirmation = vi.spyOn(Modal, 'confirm').mockReturnValue({destroy:vi.fn(),update:vi.fn()})
    processMocks.getProcessDefinitions.mockResolvedValue({content:[
      {id:'read',allowedActions:['view']},{id:'delete',allowedActions:['view','delete']}
    ],totalElements:2,number:0,size:10})
    const wrapper = shallowMount(Definition)
    await flushPromises()
    const state = wrapper.vm.$.setupState as {handleDelete:(record:unknown)=>void;handlePreview:(record:unknown)=>void;previewOpen:boolean}
    state.handleDelete({id:'read',allowedActions:['view']})
    state.handlePreview({id:'read',allowedActions:['view']})
    expect(confirmation).not.toHaveBeenCalled()
    expect(state.previewOpen).toBe(false)
    state.handleDelete({id:'delete',allowedActions:['view','delete']})
    const pending = confirmation.mock.calls[0]![0]
    principal.permissionsVersion++
    await flushPromises()
    await pending.onOk?.()
    expect(processMocks.deleteProcessDefinition).not.toHaveBeenCalled()
    wrapper.unmount()
    confirmation.mockRestore()
  })

  it('should load data on mount and render title', async () => {
    const wrapper = mount(Definition, {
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
          'a-badge': PassThrough,
          VueDraggable: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          DeleteOutlined: PassThrough,
          CloseOutlined: PassThrough,
          PoweroffOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('流程定义列表')
    expect(processMocks.getProcessDefinitions).toHaveBeenCalledWith({ name: undefined, processKey: undefined, page: 0, size: 10 })
    expect(tenantMocks.getTenants).not.toHaveBeenCalled()
    expect(routerMocks.routerReplace).toHaveBeenCalledWith({
      query: { activeTenantId: '9' },
    })
  })

  it('should preserve activeTenantId when navigating to designer', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    const wrapper = mount(Definition, {
      global: { stubs: definitionStubs },
    })
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建流程'))
    expect(createButton).toBeDefined()
    await createButton!.trigger('click')

    expect(routerMocks.routerPush).toHaveBeenCalledWith({
      path: '/workflowDesign',
      query: { activeTenantId: '11' },
    })
  })

  it('shows name and description as two distinct columns', async () => {
    processMocks.getProcessDefinitions.mockResolvedValue({
      content: [{ id: 'definition-1', name: 'Review', description: '导出测试单据审批说明', allowedActions: ['view'] }],
      totalElements: 1, number: 0, size: 10,
    })
    const TableColumnsStub = defineComponent({
      props: ['columns'],
      data: () => ({ record: { name: 'Review', description: '导出测试单据审批说明' } }),
      template: `<div><div v-for="c in columns" :key="c.dataIndex" :class="'cell-' + c.dataIndex"><slot name="bodyCell" :column="c" :record="record" /></div></div>`,
    })
    const wrapper = mount(Definition, {
      global: { stubs: { ...definitionStubs, 'a-table': TableColumnsStub } },
    })
    await flushPromises()
    const state = wrapper.vm.$.setupState as { columns: Array<{ dataIndex?: string }> }
    const indexes = state.columns.map((col) => col.dataIndex)
    expect(indexes).toContain('name')
    expect(indexes).toContain('description')
    expect(indexes.filter((key) => key === 'description')).toHaveLength(1)
    expect(wrapper.find('.cell-name').text()).toContain('Review')
    expect(wrapper.find('.cell-name').text()).not.toContain('导出测试单据审批说明')
    expect(wrapper.find('.cell-description').text()).toContain('导出测试单据审批说明')
    wrapper.unmount()
  })
})
