import request from '@tiny-platform/ui-infrastructure/utils/request'
import { ServiceRequestError } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'
import { resourceId, optionalResourceId } from './resourceId'

export interface MenuPageLink {
  id?: number
  title?: string
  url?: string
}

export interface MenuItem {
  readonly functionModule?: Readonly<{ code: string; name: string; reference: boolean }> | null
  readonly contentPage?: Readonly<MenuPageLink> | null
  readonly reusableContent?: boolean
  readonly referencedBy?: ReadonlyArray<Readonly<MenuPageLink>>
  readonly projectionKind?: 'MENU' | 'STRUCTURAL_ANCESTOR'
  id?: number
  name: string
  title: string
  type?: number
  url?: string
  uri?: string
  method?: string
  icon?: string
  showIcon?: boolean
  sort?: number
  component?: string
  redirect?: string
  hidden?: boolean
  presentation?: 'PAGE' | 'TAB'
  keepAlive?: boolean
  /**
   * 派生字段（由 requiredPermissionId 对应权限主数据回填），不作为写链主入口。
   */
  permission?: string
  requiredPermissionId?: number
  parentId?: number | null
  leaf?: boolean | number
  children?: MenuItem[]
  createdAt?: string
  updatedAt?: string
  enabled?: boolean
}

export interface MenuTreeSnapshot {
  status: 'ok'
  menus: MenuItem[]
  etag?: string
  menuConfigVersion?: string
  permissionsVersion?: string
  cacheKey?: string
  cacheHit?: boolean
}

export interface MenuTreeNotModifiedSnapshot {
  status: 'not_modified'
  etag?: string
  menuConfigVersion?: string
  permissionsVersion?: string
  cacheKey?: string
  cacheHit?: boolean
}

export type MenuTreeFetchResult = MenuTreeSnapshot | MenuTreeNotModifiedSnapshot

// 查询参数类型
export interface MenuQuery {
  name?: string
  title?: string
  url?: string
  parentId?: number | null
  hidden?: boolean
  enabled?: boolean
}

export interface MenuDefinition {
  contentSource?: 'OWN' | 'PAGE'
  contentPageId?: number
  expectedContentPageId?: number | null
  name: string
  title: string
  url: string
  icon: string
  showIcon: boolean
  sort: number
  component: string
  redirect: string
  hidden: boolean
  presentation?: 'PAGE' | 'TAB'
  keepAlive: boolean
  type: number
  parentId: number | null
  enabled: boolean
}
export interface MenuRequirement { requiredPermissionId: number; group: number; negated: boolean; fixedGrantCondition?: string | null; permissionCode?: string; permissionName?: string }
export interface MenuRequirements { revision: string; values: MenuRequirement[] }
export interface MenuRequirementsChange { expectedRevision: string; values: MenuRequirement[] }
export interface MenuMutation { definition: MenuDefinition; requirements?: MenuRequirementsChange }

// 获取菜单列表（返回list结构）
export function menuList(params: {
  name?: string
  title?: string
  parentId?: number | null
  enabled?: boolean
}) {
  // 只在 parentId 不为 undefined/null 时传递
  const queryParams: any = { ...params }
  if (queryParams.parentId === undefined || queryParams.parentId === null) {
    delete queryParams.parentId
  }
  return request.get('/sys/menus', { params: queryParams })
}

// 获取菜单树
export function menuTree() {
  return request.get('/sys/menus/tree')
}

function getApiBaseUrl(): string {
  const apiBaseUrl = import.meta.env.VITE_API_BASE_URL || ''
  return apiBaseUrl.endsWith('/') ? apiBaseUrl.slice(0, -1) : apiBaseUrl
}

function readMenuTreeHeaders(response: Response) {
  return {
    etag: response.headers.get('etag') || undefined,
    menuConfigVersion: response.headers.get('x-menu-config-version') || undefined,
    permissionsVersion: response.headers.get('x-permissions-version') || undefined,
    cacheKey: response.headers.get('x-menu-cache-key') || undefined,
    cacheHit: response.headers.get('x-menu-cache-hit') === 'true',
  }
}

export class MenuTreeHttpError extends Error {
  constructor(readonly status: number) {
    super(`菜单权限加载失败：HTTP ${status}`)
    this.name = 'MenuTreeHttpError'
  }
}

export async function fetchMenuTreeSnapshot(options: { ifNoneMatch?: string } = {}): Promise<MenuTreeFetchResult> {
  const { useAuth } = await import('@tiny-platform/ui-infrastructure/auth/auth')
  const headers = new Headers()
  headers.set('Accept', 'application/json')
  if (options.ifNoneMatch) {
    headers.set('If-None-Match', options.ifNoneMatch)
  }
  const deadline = AbortSignal.timeout(30_000)
  try {
    const response = await useAuth().fetchWithAuth(`${getApiBaseUrl()}/sys/menus/tree`, {
      method: 'GET',
      cache: 'no-store',
      credentials: 'include',
      headers,
      signal: deadline,
    })
    const metadata = readMenuTreeHeaders(response)
    if (response.status === 304) {
      return { status: 'not_modified', ...metadata }
    }
    if (!response.ok) throw new MenuTreeHttpError(response.status)
    return {
      status: 'ok',
      menus: (await response.json()) as MenuItem[],
      ...metadata,
    }
  } catch (error) {
    if (deadline.aborted) {
      throw new ServiceRequestError('timeout', '菜单加载超时', { cause: error })
    }
    throw error
  }
}

// 获取完整菜单树（包含隐藏/禁用/空目录）
export function menuTreeAll() {
  return request.get<MenuItem[]>('/sys/menus/tree/all').then(rows => rows.map(normalizeMenuDefinition))
}

export function getMenuForEdit(id: number): Promise<MenuItem> { return request.get<MenuItem>(`/sys/menus/${resourceId(id)}/edit`).then(normalizeMenuDefinition) }
export function createMenu(data: MenuMutation) { return request.post('/sys/menus', data, { resourceWriteErrorsLocally: true }) }
export function updateMenu(id: string | number, data: MenuMutation) { return request.put(`/sys/menus/${id}`, data, { resourceWriteErrorsLocally: true }) }
export function deleteMenu(id: string | number) { return request.delete(`/sys/menus/${id}`, { resourceWriteErrorsLocally: true }) }
export function batchDeleteMenus(ids: (string | number)[]) {
  return request.post('/sys/menus/batch/delete', { ids: ids.map(id => {
    const value = Number(id)
    if (!Number.isSafeInteger(value) || value <= 0) throw new Error('无效的菜单 ID')
    return value
  }) })
}
export function updateMenuSort(id: string | number, sort: number) { return request.put(`/sys/menus/${id}/sort`, { sort }, { resourceWriteErrorsLocally: true }) }
export function getMenuRequirements(id: number): Promise<MenuRequirements> { return request.get<MenuRequirements>(`/sys/menus/${id}/requirements`).then(result => ({ ...result, values: result.values.map(value => ({ ...value, requiredPermissionId: resourceId(value.requiredPermissionId) })) })) }
export function replaceMenuRequirements(id: number, data: MenuRequirementsChange) { return request.put(`/sys/menus/${id}/requirements`, data, { resourceWriteErrorsLocally: true }) }

// 根据父级ID获取子菜单
export function getMenusByParentId(parentId: number): Promise<MenuItem[]> {
  return request.get(`/sys/menus/parent/${parentId}`)
}

// 检查菜单名称是否存在
export function checkMenuNameExists(name: string, excludeId?: string | number) {
  return request.get('/sys/menus/check-name', { params: { name, excludeId } })
}

// 检查菜单路径是否存在
export function checkMenuUrlExists(url: string, excludeId?: string | number) {
  return request.get('/sys/menus/check-url', { params: { url, excludeId } })
}

// 获取菜单类型选项
export function getMenuTypeOptions() {
  return [
    { label: '目录', value: 0 },
    { label: '菜单', value: 1 },
  ]
}

function normalizeMenuDefinition(row: MenuItem): MenuItem {
  return {
    ...row, id: resourceId(row.id), parentId: optionalResourceId(row.parentId),
    contentPage: row.contentPage && normalizeMenuPageLink(row.contentPage),
    referencedBy: row.referencedBy?.map(normalizeMenuPageLink),
    children: row.children?.map(normalizeMenuDefinition),
  }
}

function normalizeMenuPageLink(link: MenuPageLink): MenuPageLink {
  return link.id == null ? link : { ...link, id: resourceId(link.id) }
}

export function getMenuDetail(id: number): Promise<MenuItem> {
  return request.get<MenuItem>(`/sys/menus/${resourceId(id)}`).then(normalizeMenuDefinition)
}
