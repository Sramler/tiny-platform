export type SchedulingPrincipal = Record<string, unknown>
export type SchedulingRequestConfig = Record<string, unknown>

export interface SchedulingRequestClient {
  get<T = any>(url: string, config?: SchedulingRequestConfig): Promise<T>
  post<T = any>(url: string, data?: unknown, config?: SchedulingRequestConfig): Promise<T>
  put<T = any>(url: string, data?: unknown, config?: SchedulingRequestConfig): Promise<T>
  delete<T = any>(url: string, config?: SchedulingRequestConfig): Promise<T>
}

export interface SchedulingUiHost {
  usePresentation?(pagePath: () => string): (key: string) => boolean
  request: SchedulingRequestClient
  getCurrentUser(): SchedulingPrincipal | null
  getAuthorities(): readonly string[]
  getActiveTenantId(): string | number | null | undefined
  resolveActiveTenantQueryValue(query: any): string | number | null | undefined
  withActiveTenantQuery(query: any, tenantId?: string | number | null): any
  isPlatformRuntimePath(path: string, module: any): boolean
  buildPlatformSchedulingPath(currentPath: string, tenantPath: string): string
  buildPlatformSchedulingQuery(query: any): any
  activeScopeChangedEvent: string
  extractError(error: unknown, fallback: string): string
}

let activeHost: SchedulingUiHost | undefined

export function configureSchedulingUi(host: SchedulingUiHost): void {
  activeHost = host
}

export function useSchedulingHost(): SchedulingUiHost {
  if (!activeHost) throw new Error('@tiny-platform/scheduling-ui 尚未配置宿主适配器')
  return activeHost
}

export const getActiveTenantId = () => useSchedulingHost().getActiveTenantId()
export const resolveActiveTenantQueryValue = (query: any) =>
  useSchedulingHost().resolveActiveTenantQueryValue(query)
export const withActiveTenantQuery = (query: any, tenantId?: string | number | null) =>
  useSchedulingHost().withActiveTenantQuery(query, tenantId)
export const isPlatformRuntimePath = (path: string, module: string) =>
  useSchedulingHost().isPlatformRuntimePath(path, module)
export const buildPlatformSchedulingPath = (currentPath: string, tenantPath: string) =>
  useSchedulingHost().buildPlatformSchedulingPath(currentPath, tenantPath)
export const buildPlatformSchedulingQuery = (query: any) =>
  useSchedulingHost().buildPlatformSchedulingQuery(query)
export const ACTIVE_SCOPE_CHANGED_EVENT = 'active-scope-changed'
