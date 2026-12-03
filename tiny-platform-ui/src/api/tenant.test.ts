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

describe('tenant API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('should request tenant list with params', async () => {
    requestMocks.get.mockResolvedValue({
      content: [{ id: 1, code: 't1', name: 'Tenant 1' }],
      totalElements: 1,
    })
    const { tenantList } = await import('@tiny-platform/tenant-ui/api/tenant')

    const result = await tenantList({ code: 't1', lifecycleStatus: 'FROZEN', page: 1, size: 10 })

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/tenants', {
      params: { code: 't1', lifecycleStatus: 'FROZEN', page: 1, size: 10 },
    })
    expect(result.content).toHaveLength(1)
    expect(result.content?.[0]?.code).toBe('t1')
  })

  it('should request tenant by id', async () => {
    requestMocks.get.mockResolvedValue({ id: 2, code: 't2', name: 'Tenant 2' })
    const { getTenantById } = await import('@tiny-platform/tenant-ui/api/tenant')

    const result = await getTenantById(2)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/tenants/2')
    expect(result.code).toBe('t2')
  })

  it('should request tenant permission summary by id', async () => {
    requestMocks.get.mockResolvedValue({ tenantId: 2, totalPermissions: 10 })
    const { getTenantPermissionSummary } = await import('@tiny-platform/tenant-ui/api/tenant')

    const result = await getTenantPermissionSummary(2)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/tenants/2/permission-summary')
    expect(result.totalPermissions).toBe(10)
  })

  it('should request tenant platform template diff by id', async () => {
    requestMocks.get.mockResolvedValue({
      tenantId: 2,
      summary: { missingInTenant: 1, extraInTenant: 0, changed: 1, totalPlatformEntries: 5, totalTenantEntries: 4 },
      diffs: [],
    })
    const { diffTenantPlatformTemplate } = await import('@tiny-platform/tenant-ui/api/tenant')

    const result = await diffTenantPlatformTemplate(2)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/tenants/2/platform-template/diff')
    expect(result.summary.changed).toBe(1)
  })

  it('commits only the original server receipt and returns pending approval', async () => {
    requestMocks.post.mockResolvedValue({ status: 'PENDING_APPROVAL', requestId: '42', processInstanceId: 'instance-1' })
    const { createTenant } = await import('@tiny-platform/tenant-ui/api/tenant')
    const command = { expectedDefinitionId: 'onboarding:1', confirmationId: 'restricted-nonce' }
    const response = await createTenant(command)
    expect(response.status).toBe('PENDING_APPROVAL')
    expect(requestMocks.post).toHaveBeenCalledWith('/sys/tenants', command)
  })
  it('prepares exact definition and fixed immutable onboarding input', async () => {
    const { precheckTenantCreate } = await import('@tiny-platform/tenant-ui/api/tenant')
    const command = { expectedDefinitionId: 'onboarding:1', input: { tenantCode: 'native', templateAssetId: '5', templateVersion: '1', templateSha256: 'a'.repeat(64) } }
    await precheckTenantCreate(command)
    expect(requestMocks.post).toHaveBeenCalledWith('/sys/tenants/precheck', command)
  })

  it('should update tenant with an explicit revision and delta', async () => {
    requestMocks.put.mockResolvedValue({ id: 4, name: 'Tenant 4 Updated' })
    const { updateTenant } = await import('@tiny-platform/tenant-ui/api/tenant')
    const data = { name: 'Tenant 4 Updated' }

    await updateTenant(4, '0', data)

    expect(requestMocks.put).toHaveBeenCalledWith('/sys/tenants/4', { expectedRevision: '0', changes: data })
  })

  it('should delete tenant through a fresh final command', async () => {
    requestMocks.delete.mockResolvedValue(undefined)
    const { deleteTenant } = await import('@tiny-platform/tenant-ui/api/tenant')

    await deleteTenant(5)

    expect(requestMocks.delete).toHaveBeenCalledWith('/sys/tenants/5')
  })

  it('should freeze tenant through a fresh final command', async () => {
    requestMocks.post.mockResolvedValue({ id: 6, lifecycleStatus: 'FROZEN' })
    const { freezeTenant } = await import('@tiny-platform/tenant-ui/api/tenant')

    await freezeTenant(6)

    expect(requestMocks.post).toHaveBeenCalledWith('/sys/tenants/6/freeze')
  })

  it('should unfreeze tenant through a fresh final command', async () => {
    requestMocks.post.mockResolvedValue({ id: 7, lifecycleStatus: 'ACTIVE' })
    const { unfreezeTenant } = await import('@tiny-platform/tenant-ui/api/tenant')

    await unfreezeTenant(7)

    expect(requestMocks.post).toHaveBeenCalledWith('/sys/tenants/7/unfreeze')
  })

  it('should decommission tenant through a fresh final command', async () => {
    requestMocks.post.mockResolvedValue({ id: 8, lifecycleStatus: 'DECOMMISSIONED' })
    const { decommissionTenant } = await import('@tiny-platform/tenant-ui/api/tenant')

    await decommissionTenant(8)

    expect(requestMocks.post).toHaveBeenCalledWith('/sys/tenants/8/decommission')
  })
})
