import { configureWorkflowUi, type WorkflowRequestClient } from '@tiny-platform/workflow-ui/host'
import { mount, shallowMount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const deployMocks = vi.hoisted(() => ({
  getDeployments: vi.fn(),
  deployProcess: vi.fn(),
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
  deploymentApi: { getDeployments: deployMocks.getDeployments, deleteDeployment: vi.fn(), deployProcess: deployMocks.deployProcess },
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

import Deployment from '@tiny-platform/workflow-ui/pages/deployment'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

const presentationState = reactive({enabled:true})
const principal = reactive({ id: '7', activeTenantId: '9', permissionsVersion: 1 })

describe('process Deployment.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    presentationState.enabled=true
    principal.permissionsVersion = 1
    const request = { get: async <T>() => undefined as T, post: async <T>() => undefined as T,
      put: async <T>() => undefined as T, delete: async <T>() => undefined as T } satisfies WorkflowRequestClient
    configureWorkflowUi({ usePresentation: () => ({visible: () => presentationState.enabled}), request, getCurrentPrincipal: () => principal,
      getCurrentUser: async () => ({ id: '7', username: 'alice' }) })
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    deployMocks.getDeployments.mockResolvedValue({ content: [], totalElements: 0, number: 0, size: 10 })
    tenantMocks.getTenants.mockResolvedValue([])
    tenantContextMocks.getActiveTenantId.mockReturnValue('9')
  })

  it('does not expose upload or submit it after its display selection is revoked', async () => {
    const wrapper=shallowMount(Deployment)
    await flushPromises()
    const submit=wrapper.findComponent({name:'AUpload'}).props('customRequest')
    presentationState.enabled=false
    await flushPromises()
    expect(wrapper.findComponent({name:'AUpload'}).exists()).toBe(false)
    submit({file:{name:'test.bpmn',text:async()=>'<bpmn/>'}})
    await flushPromises()
    expect(deployMocks.deployProcess).not.toHaveBeenCalled()
    expect(deployMocks.getDeployments).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('uploads explicit JSON content and enforces the server content limit', async () => {
    const wrapper=shallowMount(Deployment)
    await flushPromises()
    const upload=wrapper.findComponent({ name: 'AUpload' })
    const before=upload.props('beforeUpload')
    expect(before({ name: 'test.bpmn', size: 4*1024*1024+1 })).toBe(false)
    const onSuccess=vi.fn()
    upload.props('customRequest')({ file: { name: 'test.bpmn', text: async () => '<bpmn/>' }, onSuccess })
    await flushPromises()
    expect(deployMocks.deployProcess).toHaveBeenCalledWith({ bpmnXml: '<bpmn/>', name: 'test.bpmn' })
    expect(onSuccess).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('does not submit a pending upload into a changed authority context', async () => {
    const wrapper=shallowMount(Deployment)
    await flushPromises()
    let finish!: (value: string) => void
    const content=new Promise<string>(resolve => { finish=resolve })
    const onError=vi.fn()
    wrapper.findComponent({ name: 'AUpload' }).props('customRequest')({ file: { name: 'test.bpmn', text: () => content }, onError })
    principal.permissionsVersion++
    await flushPromises()
    finish('<bpmn/>')
    await flushPromises()
    expect(deployMocks.deployProcess).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('discards the old authority response and preserves server totals', async () => {
    let finish!: (page: unknown) => void
    deployMocks.getDeployments.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = shallowMount(Deployment)
    await flushPromises()
    principal.permissionsVersion++
    deployMocks.getDeployments.mockResolvedValue({ content: [], totalElements: 27, number: 0, size: 10 })
    await flushPromises()
    finish({ content: [{ id: 'stale' }], totalElements: 999, number: 0, size: 10 })
    await flushPromises()
    expect(wrapper.findComponent({ name: 'ATable' }).props('dataSource')).toEqual([])
    expect(wrapper.findComponent({ name: 'APagination' }).props('total')).toBe(27)
    wrapper.unmount()
  })

  it('uses server actions to disable selection of deployments without delete authority', async () => {
    const readOnly={ id: 'read', name: 'Read', source: '', recordTenantId: '9', deploymentTime: '', allowedActions: ['view'] }
    const deletable={ ...readOnly, id: 'delete', allowedActions: ['view','delete'] }
    deployMocks.getDeployments.mockResolvedValue({ content: [readOnly,deletable], totalElements: 2, number: 0, size: 10 })
    const wrapper=shallowMount(Deployment)
    await flushPromises()
    const selection=wrapper.findComponent({ name: 'ATable' }).props('rowSelection')
    expect(selection.getCheckboxProps(readOnly).disabled).toBe(true)
    expect(selection.getCheckboxProps(deletable).disabled).toBe(false)
    wrapper.unmount()
  })

  it('should load data on mount and render title', async () => {
    const wrapper = mount(Deployment, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-table': defineComponent({ props: ['dataSource'], template: '<div class=\"table\" />' }),
          'a-tag': PassThrough,
          'a-typography-text': PassThrough,
          'a-badge': PassThrough,
          'a-upload': PassThrough,
          VueDraggable: PassThrough,
          UploadOutlined: PassThrough,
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

    expect(wrapper.text()).toContain('部署记录列表')
    expect(deployMocks.getDeployments).toHaveBeenCalledWith({ name: undefined, page: 0, size: 10 })
    expect(tenantMocks.getTenants).not.toHaveBeenCalled()
    expect(routerMocks.routerReplace).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
