export type WorkflowPrincipal = {
  id?: string | number
  userId?: string | number
  username?: string
  nickname?: string
  activeTenantId?: string | number
  activeScopeType?: 'PLATFORM' | 'TENANT' | 'ORG' | 'DEPT'
  roles?: string[]
  authorities?: string[]
  authenticationMethods?: string[]
  [key: string]: unknown
}

export type WorkflowRequestConfig = Record<string, unknown>

export interface WorkflowRequestClient {
  get<T = unknown>(url: string, config?: WorkflowRequestConfig): Promise<T>
  post<T = unknown>(url: string, data?: unknown, config?: WorkflowRequestConfig): Promise<T>
  put<T = unknown>(url: string, data?: unknown, config?: WorkflowRequestConfig): Promise<T>
  delete<T = unknown>(url: string, config?: WorkflowRequestConfig): Promise<T>
}

export interface WorkflowUiHost {
  usePresentation?(pagePath: () => string): { visible(key: string): boolean }
  request: WorkflowRequestClient
  getCurrentPrincipal(): WorkflowPrincipal | null
  getCurrentUser(): Promise<{ id: string; username: string; nickname?: string }>
  syncTenantContextFromClaims?(payload: unknown): void
}

const WORKFLOW_HOST_KEY = Symbol.for('@tiny-platform/workflow-ui/host')

type WorkflowHostRegistry = typeof globalThis & {
  [WORKFLOW_HOST_KEY]?: WorkflowUiHost
}

export function configureWorkflowUi(host: WorkflowUiHost): void {
  ;(globalThis as WorkflowHostRegistry)[WORKFLOW_HOST_KEY] = host
}

export function useWorkflowHost(): WorkflowUiHost {
  const activeHost = (globalThis as WorkflowHostRegistry)[WORKFLOW_HOST_KEY]
  if (!activeHost) {
    throw new Error('@tiny-platform/workflow-ui 尚未配置宿主适配器')
  }
  return activeHost
}

export const workflowRequest: WorkflowRequestClient = {
  get: (url, config) => config === undefined
    ? useWorkflowHost().request.get(url)
    : useWorkflowHost().request.get(url, config),
  post: (url, data, config) => config === undefined
    ? useWorkflowHost().request.post(url, data)
    : useWorkflowHost().request.post(url, data, config),
  put: (url, data, config) => config === undefined
    ? useWorkflowHost().request.put(url, data)
    : useWorkflowHost().request.put(url, data, config),
  delete: (url, config) => config === undefined
    ? useWorkflowHost().request.delete(url)
    : useWorkflowHost().request.delete(url, config),
}
