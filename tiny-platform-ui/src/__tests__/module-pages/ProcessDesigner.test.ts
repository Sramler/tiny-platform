import { enableAutoUnmount, mount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { configureWorkflowUi } from '@tiny-platform/workflow-ui/host'

const processModelApiMocks = vi.hoisted(() => ({
  createModel: vi.fn(),
  saveModel: vi.fn(),
  getModel: vi.fn(),
  getProcessDefinitions: vi.fn(),
  getProcessDefinitionXml: vi.fn(),
}))

const modelerMocks=vi.hoisted(()=>({ importXML: vi.fn(async()=>{}), destroy: vi.fn() }))
// Avoid pulling in heavy BPMN libs in unit tests.
vi.mock('bpmn-js/lib/Modeler', () => ({
  default: class {
    importXML = modelerMocks.importXML
    saveXML = vi.fn(() => Promise.resolve({ xml: '<bpmn />' }))
    saveSVG = vi.fn(() => Promise.resolve({ svg: '<svg />' }))
    get = vi.fn(() => ({ zoom: vi.fn() }))
    destroy = modelerMocks.destroy
  },
}))
vi.mock('bpmn-js-properties-panel', () => ({
  BpmnPropertiesPanelModule: {},
  BpmnPropertiesProviderModule: {},
  CamundaPlatformPropertiesProviderModule: {},
}))
vi.mock('diagram-js-minimap', () => ({ default: {} }))
vi.mock('camunda-bpmn-moddle/resources/camunda.json', () => ({ default: {} }))
vi.mock('@tiny-platform/ui-infrastructure/utils/bpmn/utils/translateUtils', () => ({
  getTranslateModule: () => ({}),
  translateUtils: {
    addCustomTranslations: vi.fn(),
  },
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: vi.fn(),
    info: vi.fn(),
    loading: vi.fn(() => vi.fn()),
    success: vi.fn(),
    warning: vi.fn(),
  },
}))

vi.mock('@tiny-platform/workflow-ui/api', () => ({
  processModelApi: processModelApiMocks,
  processApi: processModelApiMocks,
  instanceApi: {
    startProcess: vi.fn(),
  },
}))

const tenantContextMocks = vi.hoisted(() => ({
  getActiveTenantId: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  routeQuery: {} as Record<string, unknown>,
  routePath: '/process/modeling',
  routerPush: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({
    path: routerMocks.routePath,
    query: routerMocks.routeQuery,
  }),
  useRouter: () => ({
    push: routerMocks.routerPush,
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/ui-infrastructure/utils/tenant')>()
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
const ProcessDeployResultModalStub = defineComponent({
  emits: ['go-deployment', 'go-definition'],
  template: `
    <div>
      <button class="go-deployment" @click="$emit('go-deployment')">go-deployment</button>
      <button class="go-definition" @click="$emit('go-definition')">go-definition</button>
    </div>
  `,
})

import ProcessDesigner from '@tiny-platform/workflow-ui/pages/process-designer'

function mountDesigner(props?: Record<string, unknown>) {
  return mount(ProcessDesigner, {
    props,
    global: {
      stubs: {
        'a-button': ButtonStub,
        'a-modal': PassThrough,
        'a-form': PassThrough,
        'a-form-item': PassThrough,
        'a-input': PassThrough,
        ProcessDeployResultModal: ProcessDeployResultModalStub,
        PlusOutlined: PassThrough,
        FolderOpenOutlined: PassThrough,
        RocketOutlined: PassThrough,
        DownloadOutlined: PassThrough,
        FileImageOutlined: PassThrough,
        SaveOutlined: PassThrough,
      },
    },
  })
}

async function flushDesignerMounted() {
  await new Promise((resolve) => setTimeout(resolve, 250))
  await nextTick()
  await flushAsyncTasks()
}

async function flushAsyncTasks() {
  for (let index = 0; index < 10; index += 1) {
    await Promise.resolve()
    await nextTick()
  }
}

enableAutoUnmount(afterEach)
const principal=reactive({ id:'7', activeTenantId:'9', activeScopeType:'TENANT' as const, permissionsVersion:1 })
const session = reactive({ principal })

describe('process ProcessDesigner.vue', () => {
  beforeEach(() => {
    principal.permissionsVersion=1
    session.principal = principal
    configureWorkflowUi({ usePresentation: () => ({ visible: () => true }),
      request: {
        get: (_url: string) => processModelApiMocks.getModel(),
        post: (_url: string, data?: unknown) => processModelApiMocks.createModel(data),
        put: (_url: string, data?: unknown) => processModelApiMocks.saveModel(data),
        delete: vi.fn(),
      },
      getCurrentPrincipal: () => session.principal,
      getCurrentUser: async () => ({ id: '', username: '' }),
    })
    vi.clearAllMocks()
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    routerMocks.routePath = '/process/modeling'
    tenantContextMocks.getActiveTenantId.mockReturnValue('9')
    processModelApiMocks.createModel.mockResolvedValue({
      id: 31,
      modelKey: 'platform_tenant_onboarding',
      name: '租户开通审批',
      description: '新租户入驻审批',
      scopeType: 'PLATFORM',
      recordTenantId: null,
      status: 'DRAFT',
      runtimeState: 'NOT_DEPLOYED',
      version: 1,
      bpmnXml: '<bpmn />',
      validationStatus: 'NOT_VALIDATED',
      lockVersion: 0,
    })
  })

  it('keeps the designer mounted when the refreshed session has the same authority', async () => {
    mountDesigner()
    await flushDesignerMounted()
    expect(modelerMocks.importXML).toHaveBeenCalled()

    session.principal = { ...principal }
    await nextTick()

    expect(modelerMocks.destroy).not.toHaveBeenCalled()
  })

  it('never imports model XML arriving after authority invalidation', async () => {
    routerMocks.routeQuery.modelId='7'
    let finish!: (value: unknown)=>void
    processModelApiMocks.getModel.mockImplementationOnce(()=>new Promise(resolve=>{ finish=resolve }))
    mountDesigner()
    await flushDesignerMounted()
    expect(processModelApiMocks.getModel).toHaveBeenCalled()
    principal.permissionsVersion++
    await nextTick()
    finish({ id:7, bpmnXml:'<secret-model/>', name:'Secret' })
    await flushAsyncTasks()
    expect(modelerMocks.importXML).not.toHaveBeenCalled()
    expect(modelerMocks.destroy).toHaveBeenCalled()
  })

  it('should render designer shell actions', () => {
    const wrapper = mountDesigner()

    expect(wrapper.text()).toContain('创建BPMN')
    expect(wrapper.text()).toContain('保存草稿')
  })

  it('should preserve activeTenantId when navigating from deploy result modal', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    const wrapper = mountDesigner()

    await wrapper.get('.go-deployment').trigger('click')
    expect(routerMocks.routerPush).toHaveBeenCalledWith({
      path: '/deployment',
      query: { activeTenantId: '11' },
    })

    await wrapper.get('.go-definition').trigger('click')
    expect(routerMocks.routerPush).toHaveBeenCalledWith({
      path: '/process/definition',
      query: { activeTenantId: '11' },
    })
  })

  it('should create the persisted model only when saving an unsaved draft', async () => {
    const wrapper = mountDesigner({
      initialDraft: {
        modelKey: 'platform_tenant_onboarding',
        name: '租户开通审批',
        description: '新租户入驻审批',
        bpmnXml: '<bpmn:definitions id="platform_tenant_onboarding" />',
      },
    })
    await flushDesignerMounted()

    expect(processModelApiMocks.createModel).not.toHaveBeenCalled()

    const saveButton = wrapper.findAll('button').find((button) => button.text().includes('保存草稿'))
    expect(saveButton).toBeDefined()
    await saveButton!.trigger('click')
    await flushAsyncTasks()

    expect(processModelApiMocks.createModel).toHaveBeenCalledWith(expect.objectContaining({
      modelKey: 'platform_tenant_onboarding',
      name: '租户开通审批',
      description: '新租户入驻审批',
      bpmnXml: '<bpmn />',
      svg: '<svg />',
    }))
    expect(wrapper.emitted('saved')?.[0]?.[0]).toMatchObject({
      id: 31,
      modelKey: 'platform_tenant_onboarding',
    })
  })

  it('revises the exact deployed definition and creates a draft in the same model', async () => {
    routerMocks.routeQuery.modelId = '54'
    processModelApiMocks.getModel
      .mockResolvedValueOnce({
        id: 54,
        modelKey: 'tiny_demo_usage_approval',
        name: '导出测试单据审批',
        lockVersion: 1,
        version: 1,
        deploymentId: 'approved-deployment',
        bpmnXml: '<model-snapshot/>',
      })
    processModelApiMocks.getProcessDefinitions.mockResolvedValueOnce({ content: [{
        id: 'tiny_demo_usage_approval:3:approved',
        key: 'tiny_demo_usage_approval',
        version: 3,
        deploymentId: 'approved-deployment',
      }], number: 0, size: 20, totalElements: 1 })
    processModelApiMocks.getProcessDefinitionXml.mockResolvedValueOnce({ bpmnXml: '<deployed-v3/>' })

    const wrapper = mountDesigner()
    await flushDesignerMounted()
    const button = (name: string) => wrapper.findAll('button').find(candidate => candidate.text().includes(name))!
    expect(button('保存草稿').attributes('disabled')).toBeDefined()

    await button('从已部署版本创建修订稿').trigger('click')
    await vi.waitFor(() => expect(modelerMocks.importXML).toHaveBeenLastCalledWith('<deployed-v3/>'))
    expect(processModelApiMocks.getProcessDefinitionXml).toHaveBeenCalledWith('tiny_demo_usage_approval:3:approved')
    expect(wrapper.text()).toContain('修订基线为运行 v3')
    expect(processModelApiMocks.createModel).not.toHaveBeenCalled()

    await button('保存草稿').trigger('click')
    await flushAsyncTasks()
    expect(processModelApiMocks.createModel).toHaveBeenCalledWith(expect.objectContaining({
      modelKey: 'tiny_demo_usage_approval',
      name: '导出测试单据审批',
    }))
    expect(processModelApiMocks.saveModel).not.toHaveBeenCalled()
  })
})
