import request from '@tiny-platform/ui-infrastructure/utils/request'

// 字典类型接口类型定义
export interface DictTypeItem {
  id?: number
  dictCode: string
  dictName: string
  description?: string
  recordTenantId?: number
  categoryId?: number
  isBuiltin?: boolean
  builtinLocked?: boolean
  enabled?: boolean
  sortOrder?: number
  extAttrs?: Record<string, any>
  createdAt?: string
  updatedAt?: string
  ownerKind?: 'CUSTOM' | 'BASELINE' | 'OVERLAY' | 'ORPHAN_OVERLAY'
  createdByUserId?: number
  createdBy?: string
  updatedBy?: string
}

// 字典项接口类型定义
export interface DictItem {
  id?: number
  dictTypeId: number
  dictCode?: string
  value: string
  label: string
  description?: string
  recordTenantId?: number
  isBuiltin?: boolean
  enabled?: boolean
  sortOrder?: number
  extAttrs?: Record<string, any>
  createdAt?: string
  updatedAt?: string
  ownerKind?: 'CUSTOM' | 'BASELINE' | 'OVERLAY' | 'ORPHAN_OVERLAY'
  createdByUserId?: number
  createdBy?: string
  updatedBy?: string
  baselineItemId?: number
}

export interface PlatformDictOverrideSummary {
  tenantId: number
  tenantCode?: string
  tenantName?: string
  baselineCount: number
  overriddenCount: number
  inheritedCount: number
  orphanOverlayCount: number
}

export interface PlatformDictOverrideDetail {
  value: string
  status: 'INHERITED' | 'OVERRIDDEN' | 'ORPHAN_OVERLAY'
  baselineLabel?: string
  overlayLabel?: string
  effectiveLabel?: string
  labelChanged: boolean
}

// 字典类型查询参数
export interface DictTypeQuery {
  dictCode?: string
  dictName?: string
  enabled?: boolean
  page?: number
  size?: number
}

// 字典项查询参数
export interface DictItemQuery {
  dictTypeId?: number
  value?: string
  label?: string
  enabled?: boolean
  page?: number
  size?: number
}

// 字典类型创建/更新参数
export interface DictTypeCreateUpdateDto {
  id?: number
  dictCode: string
  dictName: string
  description?: string
  categoryId?: number
  enabled?: boolean
  sortOrder?: number
}

// 字典项创建/更新参数
export interface DictItemCreateUpdateDto {
  id?: number
  dictTypeId: number
  value: string
  label: string
  description?: string
  enabled?: boolean
  sortOrder?: number
}

// 分页响应类型
export interface PageResponse<T> {
  content: T[]
  totalElements: number
  totalPages: number
  pageNumber: number
  pageSize: number
}

// ==================== 字典类型 API ====================

// 获取字典类型列表（分页）
export function getDictTypeList(params?: DictTypeQuery): Promise<PageResponse<DictTypeItem>> {
  return request.get('/dict/types', { params })
}

// 获取字典类型详情
export function getDictTypeDetail(id: number | string): Promise<DictTypeItem> {
  return request.get(`/dict/types/${id}`)
}

// 根据字典编码获取字典类型
export function getDictTypeByCode(dictCode: string): Promise<DictTypeItem> {
  return request.get(`/dict/types/code/${dictCode}`)
}

export type TenantDictTypeCommand = Pick<DictTypeCreateUpdateDto, 'dictCode' | 'dictName' | 'description' | 'categoryId'> & { enabled: boolean; sortOrder: number }
export function createDictType(data: TenantDictTypeCommand): Promise<{id: number}> {
  return request.post('/dict/types', data)
}
export function updateDictType(id: number | string, data: TenantDictTypeCommand): Promise<void> {
  return request.put(`/dict/types/${id}`, data)
}
export function deleteDictType(id: number | string): Promise<void> {
  return request.delete(`/dict/types/${id}`)
}
export function batchDeleteDictTypes(ids: number[]): Promise<void> {
  return request.post('/dict/types/batch/delete', {ids})
}

// 获取当前租户可见的字典类型列表（平台 + 当前租户）
export function getVisibleDictTypes(): Promise<DictTypeItem[]> {
  return request.get('/dict/types/current')
}

// ==================== 字典项 API ====================

// 获取字典项列表（分页）
export function getDictItemList(params?: DictItemQuery): Promise<PageResponse<DictItem>> {
  return request.get('/dict/items', { params })
}

// 获取字典项详情
export function getDictItemDetail(id: number | string): Promise<DictItem> {
  return request.get(`/dict/items/${id}`)
}

// 根据字典类型ID获取字典项列表
export function getDictItemsByType(dictTypeId: number): Promise<DictItem[]> {
  return request.get(`/dict/items/type/${dictTypeId}`)
}

// 根据字典编码获取字典项列表
export function getDictItemsByCode(dictCode: string): Promise<DictItem[]> {
  return request.get(`/dict/items/code/${dictCode}`)
}

// 根据字典编码获取字典映射（value -> label）
export function getDictMap(dictCode: string): Promise<Record<string, string>> {
  return request.get(`/dict/items/map/${dictCode}`)
}

// 根据字典编码和值获取标签
export function getDictLabel(dictCode: string, value: string): Promise<string> {
  return request.get(`/dict/items/label/${dictCode}/${value}`)
}

export type TenantDictItemCommand = Pick<DictItemCreateUpdateDto, 'dictTypeId' | 'value' | 'label' | 'description'> & { enabled: boolean; sortOrder: number }
export function createDictItem(data: TenantDictItemCommand): Promise<{id: number}> {
  return request.post('/dict/items', data)
}
export function updateDictItem(id: number | string, data: TenantDictItemCommand): Promise<void> {
  return request.put(`/dict/items/${id}`, data)
}
export function deleteDictItem(id: number | string): Promise<void> {
  return request.delete(`/dict/items/${id}`)
}
export function batchDeleteDictItems(ids: number[]): Promise<void> {
  return request.post('/dict/items/batch/delete', {ids})
}

// ==================== 平台字典 API ====================

export function getPlatformDictTypeList(params?: DictTypeQuery): Promise<PageResponse<DictTypeItem>> {
  return request.get('/platform/dict/types', { params })
}

export async function getPlatformVisibleDictTypes(): Promise<DictTypeItem[]> {
  const pageSize = 100
  const result: DictTypeItem[] = []
  let pageNumber = 0

  while (true) {
    const page = await getPlatformDictTypeList({ page: pageNumber, size: pageSize })
    const content = page.content || []
    result.push(...content)

    const totalPages = Number(page.totalPages)
    if (content.length === 0) {
      break
    }
    if (Number.isFinite(totalPages)) {
      if (pageNumber + 1 >= totalPages) {
        break
      }
    } else if (content.length < pageSize) {
      break
    }
    pageNumber += 1
  }

  return result
}

export type PlatformDictTypeCommand = Pick<DictTypeCreateUpdateDto, 'dictCode' | 'dictName' | 'description' | 'categoryId'> & { enabled: boolean; sortOrder: number }
export type PlatformDictItemCommand = Pick<DictItemCreateUpdateDto, 'dictTypeId' | 'value' | 'label' | 'description'> & { enabled: boolean; sortOrder: number }

export function createPlatformDictType(data: PlatformDictTypeCommand): Promise<{ id: number }> {
  return request.post('/platform/dict/types', data)
}
export function updatePlatformDictType(id: number | string, data: PlatformDictTypeCommand): Promise<void> {
  return request.put(`/platform/dict/types/${id}`, data)
}
export function deletePlatformDictType(id: number | string): Promise<void> {
  return request.delete(`/platform/dict/types/${id}`)
}
export function getPlatformDictItemList(params?: DictItemQuery): Promise<PageResponse<DictItem>> {
  return request.get('/platform/dict/items', { params })
}
export function createPlatformDictItem(data: PlatformDictItemCommand): Promise<{ id: number }> {
  return request.post('/platform/dict/items', data)
}
export function updatePlatformDictItem(id: number | string, data: PlatformDictItemCommand): Promise<void> {
  return request.put(`/platform/dict/items/${id}`, data)
}
export function deletePlatformDictItem(id: number | string): Promise<void> {
  return request.delete(`/platform/dict/items/${id}`)
}

export function getPlatformDictOverrides(
  dictTypeId: number | string,
): Promise<PlatformDictOverrideSummary[]> {
  return request.get(`/platform/dict/types/${dictTypeId}/overrides`)
}

export function getPlatformDictOverrideDetails(
  dictTypeId: number | string,
  tenantId: number | string,
): Promise<PlatformDictOverrideDetail[]> {
  return request.get(`/platform/dict/types/${dictTypeId}/overrides/${tenantId}`)
}

export function getDictOverlayCandidates(type: number): Promise<DictItem[]> {
  return request.get(`/dict/types/${type}/overlay-candidates`)
}
export function getDictOverlayDetail(id: number): Promise<DictItem> { return request.get(`/dict/overlays/${id}`) }
export function createDictOverlay(data: {baselineItemId: number; label: string}): Promise<{id: number}> {
  return request.post('/dict/overlays', data)
}
export function updateDictOverlay(id: number, data: {label: string}): Promise<void> {
  return request.put(`/dict/overlays/${id}`, data)
}
export function deleteDictOverlay(id: number): Promise<void> { return request.delete(`/dict/overlays/${id}`) }
