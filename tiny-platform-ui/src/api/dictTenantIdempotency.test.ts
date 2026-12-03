import { beforeEach, describe, expect, it, vi } from 'vitest'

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

describe('dict/tenant API idempotency', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.clearAllMocks()
  })

  it('dictionary commands reach the final PEP without response caching', async () => {
    const {
      createDictType,
      updateDictType,
      deleteDictType,
      batchDeleteDictTypes,
      createDictItem,
      updateDictItem,
      deleteDictItem,
      batchDeleteDictItems,
    } = await import('@tiny-platform/dict-ui/api/dict')
    const dictType = { dictCode: 'STATUS', dictName: '状态', enabled: true, sortOrder: 0 }
    const dictItem = { dictTypeId: 9, value: 'enabled', label: '启用', enabled: true, sortOrder: 0 }
    const dictTypeIds = [3, 4]
    const dictItemIds = [7, 8]

    await createDictType(dictType)
    await updateDictType(3, dictType)
    await deleteDictType(3)
    await batchDeleteDictTypes(dictTypeIds)
    await createDictItem(dictItem)
    await updateDictItem(7, dictItem)
    await deleteDictItem(7)
    await batchDeleteDictItems(dictItemIds)

    expect(mocks.post).toHaveBeenCalledWith('/dict/types', dictType)
    expect(mocks.put).toHaveBeenCalledWith('/dict/types/3', dictType)
    expect(mocks.delete).toHaveBeenCalledWith('/dict/types/3')
    expect(mocks.post).toHaveBeenCalledWith('/dict/types/batch/delete', {ids: dictTypeIds})
    expect(mocks.post).toHaveBeenCalledWith('/dict/items', dictItem)
    expect(mocks.put).toHaveBeenCalledWith('/dict/items/7', dictItem)
    expect(mocks.delete).toHaveBeenCalledWith('/dict/items/7')
    expect(mocks.post).toHaveBeenCalledWith('/dict/items/batch/delete', {ids: dictItemIds})
  })

  it('keeps pending create contract and avoids cached profile or lifecycle responses', async () => {
    const { createTenant, updateTenant, deleteTenant } = await import('@tiny-platform/tenant-ui/api/tenant')
    const createData = { expectedDefinitionId: 'onboarding:1', confirmationId: 'restricted-nonce' }
    const updateData = { name: 'Tenant B' }

    await createTenant(createData)
    await updateTenant(11, '0', updateData)
    await deleteTenant(11)

    expect(mocks.post).toHaveBeenCalledWith('/sys/tenants', createData)
    expect(mocks.put).toHaveBeenCalledWith('/sys/tenants/11', { expectedRevision: '0', changes: updateData })
    expect(mocks.delete).toHaveBeenCalledWith('/sys/tenants/11')
  })
})
