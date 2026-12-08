import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureWorkflowUi } from '@tiny-platform/workflow-ui/host'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

const tenantMocks = vi.hoisted(() => ({
  syncTenantContextFromClaims: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    post: requestMocks.post,
    put: requestMocks.put,
    delete: requestMocks.delete,
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  syncTenantContextFromClaims: tenantMocks.syncTenantContextFromClaims,
}))

describe('process API (read & validate)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    configureWorkflowUi({
      request: requestMocks,
      getCurrentPrincipal: () => null,
      getCurrentUser: async () => ({ id: '', username: '' }),
      syncTenantContextFromClaims: tenantMocks.syncTenantContextFromClaims,
    })
  })

  it('allows platform deployment operations while keeping definition delete tenant-only', async () => {
    configureWorkflowUi({request:requestMocks,getCurrentPrincipal:()=>({id:'7',activeScopeType:'PLATFORM'}),getCurrentUser:async()=>({id:'7',username:'admin'})})
    const {processApi,deploymentApi}=await import('@tiny-platform/workflow-ui/api')
    await deploymentApi.getDeployments()
    await deploymentApi.deleteDeployment('d1')
    expect(()=>processApi.deleteProcessDefinition('d1')).toThrow('租户作用域')
    expect(requestMocks.get).toHaveBeenCalledWith('/process/deployments', { params: {} })
    expect(requestMocks.delete).toHaveBeenCalledExactlyOnceWith('/process/deployment/d1')
  })

  describe('processApi', () => {
    it('requests authorized definition summaries with server pagination', async () => {
      const page = { content: [{ id: 'def-1', key: 'demo', name: 'Demo' }], totalElements: 11, number: 1, size: 10 }
      requestMocks.get.mockResolvedValue(page)
      const { processApi } = await import('@tiny-platform/workflow-ui/api')
      const query = { name: 'Demo', processKey: 'demo', page: 1, size: 10 }
      expect(await processApi.getProcessDefinitions(query)).toEqual(page)
      expect(requestMocks.get).toHaveBeenCalledWith('/process/definitions', { params: query })
    })

    it('should request process definition xml', async () => {
      requestMocks.get.mockResolvedValue({ bpmnXml: '<bpmn/>' })
      const { processApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await processApi.getProcessDefinitionXml('def-1')

      expect(requestMocks.get).toHaveBeenCalledWith('/process/definition/def-1/xml')
      expect(result.bpmnXml).toBe('<bpmn/>')
    })

    it('should validate BPMN xml', async () => {
      requestMocks.post.mockResolvedValue({ success: true, valid: true, message: 'ok', warnings: [], fixedBpmnXml: null })
      const { processApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await processApi.validateBpmnXml('<bpmn/>')

      expect(requestMocks.post).toHaveBeenCalledWith('/process/validate', '<bpmn/>', {
        headers: { 'Content-Type': 'application/xml' },
      })
      expect(result.valid).toBe(true)
    })
  })

  describe('deploymentApi', () => {
    it('requests deployment summaries using server page and search intent', async () => {
      requestMocks.get.mockResolvedValue({ content: [{ id: 'dep-1', name: 'Deploy 1' }], totalElements: 1, number: 0, size: 20 })
      const { deploymentApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await deploymentApi.getDeployments({ name: 'Deploy', page: 0, size: 20 })

      expect(requestMocks.get).toHaveBeenCalledWith('/process/deployments', { params: { name: 'Deploy', page: 0, size: 20 } })
      expect(result.content).toHaveLength(1)
    })
  })

  describe('processModelApi', () => {
    it('should use design-state process model endpoints', async () => {
      requestMocks.get.mockResolvedValueOnce([{ id: 1, modelKey: 'leave_process' }])
      requestMocks.get.mockResolvedValueOnce([{ modelKey: 'leave_process', versionCount: 1 }])
      requestMocks.post.mockResolvedValueOnce({ id: 1, modelKey: 'leave_process' })
      requestMocks.put.mockResolvedValueOnce({ id: 1, modelKey: 'leave_process' })
      const { processModelApi } = await import('@tiny-platform/workflow-ui/api')

      await processModelApi.listModels()
      await processModelApi.listModelGroups()
      await processModelApi.createModel({ name: 'Leave Process', bpmnXml: '<bpmn />' })
      await processModelApi.saveModel(1, { name: 'Leave Process', bpmnXml: '<bpmn />', lockVersion: 0 })
      await processModelApi.deleteModel(1)

      expect(requestMocks.get).toHaveBeenCalledWith('/process/models', { params: {} })
      expect(requestMocks.get).toHaveBeenCalledWith('/process/models/groups', { params: {} })
      expect(requestMocks.post).toHaveBeenCalledWith('/process/models', { name: 'Leave Process', bpmnXml: '<bpmn />' })
      expect(requestMocks.put).toHaveBeenCalledWith('/process/models/1', { name: 'Leave Process', bpmnXml: '<bpmn />', lockVersion: 0 })
      expect(requestMocks.delete).toHaveBeenCalledWith('/process/models/1')
    })
  })

  describe('historyApi', () => {
    it('uses distinct paged history APIs with explicit intent filters', async () => {
      const page = {content:[],totalElements:0,number:0,size:10}
      requestMocks.get.mockResolvedValue(page)
      const { historyApi } = await import('@tiny-platform/workflow-ui/api')
      await historyApi.getHistoricInstances({ended:true,page:0,size:10})
      await historyApi.getHistoricTasks({processInstanceId:'i-1',page:0,size:10})
      expect(requestMocks.get).toHaveBeenCalledWith('/process/history/instances',{params:{ended:true,page:0,size:10}})
      expect(requestMocks.get).toHaveBeenCalledWith('/process/history/tasks',{params:{processInstanceId:'i-1',page:0,size:10}})
    })
  })

  describe('instanceApi', () => {
    it('should request process instances with optional params', async () => {
      requestMocks.get.mockResolvedValue({content: [{ id: 'inst-1', state: 'active' }], totalElements: 1, number: 0, size: 10})
      const { instanceApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await instanceApi.getProcessInstances({state: 'active', page: 0, size: 10})

      expect(requestMocks.get).toHaveBeenCalledWith('/process/instances', {
        params: { state: 'active', page: 0, size: 10 },
      })
      expect(result.content).toHaveLength(1)
      expect(result.totalElements).toBe(1)
    })


  })

  describe('taskApi', () => {
    it('should request policy-filtered task page', async () => {
      requestMocks.get.mockResolvedValue({ content: [{ id: 'task-1', assignee: '7' }], totalElements: 1, number: 0, size: 10 })
      const { taskApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await taskApi.getTasks({ assignee: '7', processInstanceId: 'inst-1', page: 0, size: 10 })

      expect(requestMocks.get).toHaveBeenCalledWith('/process/tasks', {
        params: { assignee: '7', processInstanceId: 'inst-1', page: 0, size: 10 },
      })
      expect(result.content).toHaveLength(1)
      expect(result.totalElements).toBe(1)
    })
  })

  describe('historyApi', () => {
    it('should request historic instances', async () => {
      requestMocks.get.mockResolvedValue([{ id: 'inst-1', endTime: '2026-01-01' }])
      const { historyApi } = await import('@tiny-platform/workflow-ui/api')

      await historyApi.getHistoricInstances({ended:true,page:0,size:10})

      expect(requestMocks.get).toHaveBeenCalledWith('/process/history/instances', {
        params: { ended:true,page:0,size:10 },
      })
    })

    it('should request historic tasks by process instance id', async () => {
      requestMocks.get.mockResolvedValue([])
      const { historyApi } = await import('@tiny-platform/workflow-ui/api')

      await historyApi.getHistoricTasks({processInstanceId:'inst-1',page:0,size:10})

      expect(requestMocks.get).toHaveBeenCalledWith('/process/history/tasks', {
        params: { processInstanceId: 'inst-1', page:0, size:10 },
      })
    })
  })

  it('does not expose a second workflow identity tenant CRUD', async () => {
    const api = await import('@tiny-platform/workflow-ui/api')
    expect(api).not.toHaveProperty('tenantApi')
  })

  describe('maintenanceApi', () => {
    it('should request engine info', async () => {
      requestMocks.get.mockResolvedValue({ name: 'Camunda', version: '7.20' })
      const { maintenanceApi } = await import('@tiny-platform/workflow-ui/api')

      await maintenanceApi.getEngineInfo()

      expect(requestMocks.get).toHaveBeenCalledWith('/process/engine/info')
    })

    it('should request health check', async () => {
      requestMocks.get.mockResolvedValue({ status: 'UP', message: 'ok', timestamp: 123456 })
      const { maintenanceApi } = await import('@tiny-platform/workflow-ui/api')

      const result = await maintenanceApi.healthCheck()

      expect(requestMocks.get).toHaveBeenCalledWith('/process/health')
      expect(result.status).toBe('UP')
    })
  })
})
