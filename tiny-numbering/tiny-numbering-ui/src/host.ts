export type NumberingPrincipal = {
  id?: string | number
  userId?: string | number
  username?: string
  userCode?: string
  activeTenantId?: string | number
  activeScopeType?: 'PLATFORM' | 'TENANT' | 'ORG' | 'DEPT'
  roles?: string[]
  authorities?: string[]
  authenticationMethods?: string[]
  [key: string]: unknown
}

export type NumberingRequestConfig = Record<string, unknown>

export interface NumberingRequestClient {
  get<T>(url: string, config?: NumberingRequestConfig): Promise<T>
  post<T = unknown>(url: string, data?: unknown, config?: NumberingRequestConfig): Promise<T>
  put<T = unknown>(url: string, data?: unknown, config?: NumberingRequestConfig): Promise<T>
  delete<T = unknown>(url: string, config?: NumberingRequestConfig): Promise<T>
}

export interface NumberingUiHost {
  request: NumberingRequestClient
  getCurrentUser(): NumberingPrincipal | null
  getAuthorities(): readonly string[]
  usePresentation(): (key: string) => boolean
}

let activeHost: NumberingUiHost | undefined

export function configureNumberingUi(host: NumberingUiHost): void {
  activeHost = host
}

export function useNumberingHost(): NumberingUiHost {
  if (!activeHost) {
    throw new Error('@tiny-platform/numbering-ui 尚未配置宿主适配器')
  }
  return activeHost
}
