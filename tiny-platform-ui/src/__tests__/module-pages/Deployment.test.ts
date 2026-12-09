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

  it('never exposes the manual upload entry nor reaches the direct deploy endpoint', async () => {
    // 单一部署通道（§17.7）：/process/deploy (MANUAL_UPLOAD) 不再是 UI 可达入口。
    // 部署只能走流程建模页的 /validate → /deploy 治理轨。
    const wrapper=shallowMount(Deployment)
    await flushPromises()
    expect(wrapper.findComponent({name:'AUpload'}).exists()).toBe(false)
    expect(deployMocks.deployProcess).not.toHaveBeenCalled()
    presentationState.enabled=false
    await flushPromises()
    expect(wrapper.findComponent({name:'AUpload'}).exists()).toBe(false)
    expect(deployMocks.deployProcess).not.toHaveBeenCalled()
    expect(deployMocks.getDeployments).toHaveBeenCalled()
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
          VueDraggable: PassThrough,
          InfoCircleOutlined: PassThrough,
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
