import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    post: requestMocks.post,
    put: requestMocks.put,
    delete: requestMocks.delete,
  },
}))

describe('resource API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('requests a current projection without a generic API allow probe', async () => {
    const { getUiActionProjection } = await import('@tiny-platform/access-control-ui/api/navigation')
    await getUiActionProjection('/system/user')
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/navigation/ui-actions', { params: { pagePath: '/system/user' }, timeout: 30_000, uiProjectionForbiddenLocally: true })
  })
  it('uses independent carrier namespaces and complete requirements', async () => {
    const api = await import('@tiny-platform/access-control-ui/api/carrier')
    requestMocks.get.mockResolvedValue({id:'7',tenantId:null})
    await api.getCarrier('UI_ACTION', 7)
    await api.getCarrier('API_ENDPOINT', 7)
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/ui-actions/7')
    expect(requestMocks.get).toHaveBeenCalledWith('/sys/api-endpoints/7')
    const values = [{ requiredPermissionId: 9, group: 3, negated: true }]
    await api.replaceCarrierRequirements('UI_ACTION', 7, { expectedRevision:'3', values })
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/ui-actions/7/requirements', { expectedRevision:'3', values }, { resourceWriteErrorsLocally: true })
    expect(() => api.deleteCarriers('UI_ACTION', [7, 7])).toThrow()
  })
})
