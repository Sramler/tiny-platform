import { computed, ref } from 'vue'
import type { ComputedRef, Ref } from 'vue'
import { logger } from '@tiny-platform/ui-infrastructure/utils/logger'
import { sanitizeInternalRedirect } from '@tiny-platform/ui-infrastructure/utils/redirect'
import { addCorrelationIdToFetchOptions, clearCorrelationId } from '@tiny-platform/ui-infrastructure/utils/correlationId'
import { clearActiveTenantId, getActiveTenantId, syncTenantContextFromClaims } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { dispatchAuthorizationRuntimeReset } from '@tiny-platform/ui-infrastructure/runtime/authorizationRuntimeEvents'
import { ensureCsrfToken, isUnsafeHttpMethod } from '@tiny-platform/ui-infrastructure/utils/csrf'
import { isPageUnloading } from '@tiny-platform/ui-infrastructure/utils/pageLifecycle'
import { normalizeIdentityProjection } from './runtimeIdentity'

export type SessionPrincipal = Record<string, unknown> & {
  id?: string | number
  userId?: string | number
  username?: string
  userCode?: string
  nickname?: string
  activeTenantId?: string | number
  activeScopeType?: 'PLATFORM' | 'TENANT' | 'ORG' | 'DEPT'
  activeScopeId?: string | number | null
  permissionsVersion?: string | null
  authorities?: string[]
  authenticationMethods?: string[]
  roles?: string[]
}

export interface AuthContext {
  user: Ref<SessionPrincipal | null>
  isAuthenticated: ComputedRef<boolean>
  login: (returnUrl?: string) => Promise<void>
  logout: () => Promise<void>
  refreshSessionPrincipal: () => Promise<SessionPrincipal | null>
  fetchWithAuth: (url: string, options?: RequestInit) => Promise<Response>
}

const user = ref<SessionPrincipal | null>(null)
const isAuthenticated = computed(() => user.value !== null)
let authInitializationPromise: Promise<void> | null = null
let principalRefreshGeneration = 0
let logoutInProgress = false

const normalizeApiBaseUrl = (): string => {
  const apiBaseUrl = import.meta.env.VITE_API_BASE_URL || ''
  return apiBaseUrl.endsWith('/') ? apiBaseUrl.slice(0, -1) : apiBaseUrl
}

const appendTenantHeader = (headers: Headers): void => {
  const activeTenantId = getActiveTenantId()
  if (activeTenantId) headers.set('X-Active-Tenant-Id', activeTenantId)
}

/** Invalidate both the visible principal and pending reads on local/cross-tab runtime reset. */
export function resetSessionPrincipal(): void {
  ++principalRefreshGeneration
  user.value = null
  authInitializationPromise = null
  clearActiveTenantId()
}

/** Drop advisory permissions while retaining the session identity so a later revalidation can recover. */
export function invalidateSessionAuthorization(): void {
  ++principalRefreshGeneration
  if (user.value) user.value = { ...user.value, permissionsVersion: null, authorities: [], roles: [] }
}

export async function refreshSessionPrincipal(options: { signal?: AbortSignal } = {}): Promise<SessionPrincipal | null> {
  if (logoutInProgress) return null
  const generation = ++principalRefreshGeneration
  try {
    const response = await fetch(`${normalizeApiBaseUrl()}/sys/users/current`, {
      method: 'GET',
      credentials: 'include',
      signal: options.signal,
      headers: { Accept: 'application/json' },
    })
    if (generation !== principalRefreshGeneration || logoutInProgress || options.signal?.aborted) return user.value
    if (response.status === 401 || response.status === 403) {
      user.value = null
      clearActiveTenantId()
      return null
    }
    if (!response.ok) throw new Error(`session bootstrap failed with status ${response.status}`)
    const principal: SessionPrincipal = normalizeIdentityProjection((await response.json()) as SessionPrincipal)
    if (generation !== principalRefreshGeneration || logoutInProgress || options.signal?.aborted) return user.value
    user.value = principal
    syncTenantContextFromClaims(principal)
    return principal
  } catch (error) {
    // A failed older bootstrap must not erase a newer scope or authorization snapshot.
    if (generation !== principalRefreshGeneration || logoutInProgress || options.signal?.aborted) return user.value
    throw error
  }
}

export const login = async (returnUrl?: string): Promise<void> => {
  const redirect = sanitizeInternalRedirect(
    returnUrl || `${window.location.pathname}${window.location.search}`,
  )
  const query = new URLSearchParams()
  if (redirect && redirect !== '/login') query.set('redirect', redirect)
  window.location.assign(`/login${query.size ? `?${query.toString()}` : ''}`)
}

export const logout = async (): Promise<void> => {
  logoutInProgress = true
  resetSessionPrincipal()
  try {
    const csrf = await ensureCsrfToken(normalizeApiBaseUrl())
    const response = await fetch(
      `${normalizeApiBaseUrl()}/auth/logout`,
      addCorrelationIdToFetchOptions({
        method: 'POST',
        credentials: 'include',
        redirect: 'manual',
        headers: { Accept: 'application/json', [csrf.headerName]: csrf.token },
      }),
    )
    if (!response.ok && response.status !== 0) {
      throw new Error(`logout failed with status ${response.status}`)
    }
  } finally {
    resetSessionPrincipal()
    clearCorrelationId()
    dispatchAuthorizationRuntimeReset('logout', { message: '用户退出登录，清理授权运行态' })
    logoutInProgress = false
  }
  window.location.assign('/login')
}

export async function initAuth(): Promise<void> {
  try {
    await refreshSessionPrincipal()
  } catch (error) {
    if (isPageUnloading()) return
    logger.error('[Session] 初始化认证状态失败', error)
    user.value = null
    clearActiveTenantId()
  }
}

export function ensureAuthInitialized(options: { force?: boolean } = {}): Promise<void> {
  if (!authInitializationPromise || options.force) authInitializationPromise = initAuth()
  return authInitializationPromise
}

export function useAuth(): AuthContext {
  const fetchWithAuth = async (url: string, options: RequestInit = {}) => {
    // A caller may own the deadline through response body consumption.
    const controller = options.signal ? undefined : new AbortController()
    const timeout = controller ? setTimeout(() => controller.abort(), 8000) : undefined
    try {
      const headers = new Headers(options.headers)
      headers.delete('Authorization')
      if (isUnsafeHttpMethod(options.method)) {
        const csrf = await ensureCsrfToken(normalizeApiBaseUrl())
        headers.set(csrf.headerName, csrf.token)
      }
      appendTenantHeader(headers)
      return await fetch(url, {
        ...addCorrelationIdToFetchOptions({ ...options, headers }),
        credentials: 'include',
        signal: options.signal ?? controller?.signal,
      })
    } finally {
      clearTimeout(timeout)
    }
  }

  return { user, isAuthenticated, login, logout, refreshSessionPrincipal, fetchWithAuth }
}

export const initPromise = Promise.resolve()
