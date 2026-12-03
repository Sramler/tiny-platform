import { beforeEach, describe, expect, it, vi } from 'vitest'
import { configureWorkflowUi } from '@tiny-platform/workflow-ui/host'

const mocks = vi.hoisted(() => ({
  post: vi.fn(),
  put: vi.fn(),
  get: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    post: mocks.post,
    put: mocks.put,
    get: mocks.get,
    delete: mocks.delete,
  },
}))

describe('process API idempotency', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    configureWorkflowUi({
      request: mocks,
      getCurrentPrincipal: () => null,
      getCurrentUser: async () => ({ id: '', username: '' }),
    })
  })

  it('should attach idempotency config for process mutations', async () => {
    const { processApi, processModelApi, deploymentApi, instanceApi, taskApi } = await import('@tiny-platform/workflow-ui/api')
    const deployInfo = { bpmnXml: '<xml />', name: 'demo' }
    const startData = { processKey: 'demo', expectedDefinitionId: 'definition-1', variables: { orderId: 'A-1' } }
    const completeData = { taskId: 'task-2', variables: { approved: true } }
    const modelCreate = { name: 'Demo', bpmnXml: '<xml />' }
    const modelUpdate = { name: 'Demo', bpmnXml: '<xml />', lockVersion: 0 }

    await processApi.deleteProcessDefinition('def-1')
    await processModelApi.createModel(modelCreate)
    await processModelApi.saveModel(7, modelUpdate)
    await processModelApi.deployModel(7)
    await processModelApi.deleteModel(7)
    await deploymentApi.deployProcess(deployInfo)
    await deploymentApi.deleteDeployment('dep-1')
    await instanceApi.startProcess(startData)
    await instanceApi.suspendInstance('inst-1')
    await instanceApi.activateInstance('inst-1')
    const cancellation = { commandId: '10000000-0000-4000-8000-000000000001', expectedDefinitionId: 'definition-1', expectedEngineRevision: '7', expectedRequestRevision: '3', expectedAuthorityStamp: 'verified-platform-actor7-version2', reason: 'Reviewed cancellation' }
    await instanceApi.cancellationPreview('inst-1')
    await instanceApi.cancelInstance('inst-1', cancellation)
    await instanceApi.cancelInstance('inst-1', cancellation)
    await instanceApi.claimTask('task-1')
    await instanceApi.completeTask('task-1', { approved: true })
    await taskApi.claimTask('task-2')
    await taskApi.completeTask(completeData)

    expect(mocks.delete).toHaveBeenCalledWith('/process/definition/def-1')
    expect(mocks.post).toHaveBeenCalledWith('/process/models', modelCreate)
    expect(mocks.put).toHaveBeenCalledWith('/process/models/7', modelUpdate)
    expect(mocks.post).toHaveBeenCalledWith('/process/models/7/deploy', null)
    expect(mocks.delete).toHaveBeenCalledWith('/process/models/7')
    expect(mocks.post).toHaveBeenCalledWith('/process/deploy', deployInfo)
    expect(mocks.delete).toHaveBeenCalledWith('/process/deployment/dep-1')
    expect(mocks.post).toHaveBeenCalledWith('/process/start', startData.variables, {
      params: { processKey: 'demo', expectedDefinitionId: 'definition-1', phase: 'COMMIT' },
    })
    expect(mocks.post).toHaveBeenCalledWith('/process/instance/inst-1/suspend', null)
    expect(mocks.post).toHaveBeenCalledWith('/process/instance/inst-1/activate', null)
    expect(mocks.get).toHaveBeenCalledWith('/process/instance/inst-1/cancellation-preview')
    expect(mocks.delete.mock.calls.filter(([url]) => url === '/process/instance/inst-1')).toEqual([
      ['/process/instance/inst-1', { data: cancellation }],
      ['/process/instance/inst-1', { data: cancellation }],
    ])
    expect(mocks.post).toHaveBeenCalledWith('/process/task/task-1/claim', null, {
      idempotency: {
        scope: 'process-task:claim:task-1',
        payload: { taskId: 'task-1' },
        mode: 'submit',
      },
    })
    expect(mocks.post).toHaveBeenCalledWith('/process/task/task-2/complete', completeData.variables, {
      idempotency: {
        scope: 'process-task:complete:task-2',
        payload: completeData,
        mode: 'submit',
      },
    })

  })
})
