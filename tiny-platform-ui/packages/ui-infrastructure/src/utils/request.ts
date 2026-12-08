import { requestOperationVerification } from './operationVerification'
// HTTP请求工具
import axios from 'axios'
import type {
  AxiosInstance,
  AxiosRequestConfig,
  AxiosResponse,
  InternalAxiosRequestConfig,
} from 'axios'
import { logout } from '@tiny-platform/ui-infrastructure/auth/auth'
import router from './navigation'
// 引入业务关联 ID 工具；实际 traceId 由服务端响应提供。
import { getOrCreateCorrelationId, generateRequestId } from '@tiny-platform/ui-infrastructure/utils/correlationId'
import {
  createIdempotencyFingerprint,
  createIdempotencyHeaders,
  createSubmitIdempotencyKey,
} from '@tiny-platform/ui-infrastructure/utils/idempotency'
import {
  clearTenantContext,
  getActiveTenantId,
  getLoginMode,
} from '@tiny-platform/ui-infrastructure/utils/tenant'
import { isPlatformRuntimePath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import { persistentLogger } from '@tiny-platform/ui-infrastructure/utils/logger'
// 引入 Problem 响应解析工具
import { extractErrorFromAxios, extractErrorInfo } from '@tiny-platform/ui-infrastructure/utils/problemParser'
import { classifyServiceThrownError, isAbortError } from './serviceRequestError'
import { dispatchAuthorizationRuntimeReset } from '@tiny-platform/ui-infrastructure/runtime/authorizationRuntimeEvents'
import { requestAuthorizationRecheck } from '@tiny-platform/ui-infrastructure/runtime/authorizationRevalidation'
import { ensureCsrfToken, isUnsafeHttpMethod } from '@tiny-platform/ui-infrastructure/utils/csrf'

export type RequestIdempotencyMode = 'deterministic' | 'submit'

export type RequestIdempotencyOptions = {
  scope: string
  payload?: unknown
  key?: string
  mode?: RequestIdempotencyMode
}

export type TinyRequestConfig = AxiosRequestConfig & {
  /** The GET consumer renders a retry for a client-side timeout. */
  readTimeoutLocally?: boolean
  /** Keep a background export receipt visible when its file cannot be served. */
  nativeExportDownloadErrorsLocally?: boolean
  /** Only native demo create/update form rejections stay local; authentication failures stay global. */
  nativeDemoDraftErrorsLocally?: boolean
  /** Result checks preserve unresolved drafts; this flag never proves a prior write was rejected. */
  nativeDemoResultErrorsLocally?: boolean
  /** The create receipt has already been confirmed before this optional list refresh. */
  nativeDemoListAfterCreate?: boolean
  /** Preserve a policy proposal/review draft on rejected writes; never converts rejection to success. */
  resourceWriteErrorsLocally?: boolean
  policyPublicationWriteErrorsLocally?: boolean
  policyPublicationReadErrorsLocally?: boolean
  workloadScopeLookupErrorsLocally?: boolean
  operationVerificationConfigErrorsLocally?: boolean
  operationVerificationErrorsLocally?: boolean
  idempotency?: RequestIdempotencyOptions
  /** Optional UI projection handles denial/unavailability locally and fails closed. */
  uiProjectionForbiddenLocally?: boolean
  /** The workbench renders failures of its two optional, read-only metrics requests. */
  dashboardMetricsErrorsLocally?: boolean
  /** Preserve the navigation editor draft when its explicit save is denied. */
  navigationGrantWriteForbiddenLocally?: boolean
  roleAuthorizationRecheckErrorsLocally?: boolean
  roleGrantDetailTemporaryErrorsLocally?: boolean
  /** Keep explicit business grant save denials in the editor without discarding its draft. */
  permissionGrantWriteForbiddenLocally?: boolean
  /** Limited optional numbering governance reads; business calls retain global errors. */
  numberingGovernanceForbiddenLocally?: boolean
  /** The role proposal form is independent of permission to read the review queue. */
  roleApprovalPrecheckErrorsLocally?: boolean
  roleApprovalDecisionForbiddenLocally?: boolean
  roleApprovalSubmitForbiddenLocally?: boolean
  roleApprovalQueueForbiddenLocally?: boolean
  roleApprovalOptionsErrorsLocally?: boolean
}

const nativeDemoDraftRejections = new WeakMap<object, string>()
// Existing authentication/scope error contracts, including TenantContextFilter and TenantContextContract.
const nativeDemoContextErrors = new Set(['missing_tenant', 'invalid_tenant', 'invalid_scope', 'invalid_active_scope',
  'tenant_unavailable', 'tenant_mismatch', 'tenant_decommissioned', 'tenant_frozen', 'token_revoked', 'stale_permissions',
  'authorization_refresh_required', 'active_scope_switch_requires_session_principal', 'bearer_subject_user_mismatch'])
export function isDeniedDemoListAfterCreate(error: any): boolean {
  const config = error?.config as TinyRequestConfig | undefined
  const data = error?.response?.data
  return config?.nativeDemoListAfterCreate === true && config.method?.toLowerCase() === 'get'
    && (config.url === '/demo/export-usage' || config.url === '/demo/export-usage/edit-candidates')
    && error.response?.status === 403
    && ['', 'about:blank'].includes(readProblemErrorCode(data))
    && !isTokenRevokedError(error) && !isStalePermissionsError(error)
    && ['NO_COMPLETE_AUTHORIZATION', 'EXPLICIT_DENY', 'PLATFORM_CONSTRAINT'].includes(data?.reason)
}
function nativeDemoDraftTarget(error: any): string | undefined {
  const config = error?.config as TinyRequestConfig | undefined
  if (config?.nativeDemoDraftErrorsLocally !== true || config.method?.toLowerCase() !== 'post'
    || !/^\/demo\/export-usage\/(?:(?:prepare|commit)\/(?:create|update|generate)|reserve\/generate|reservations\/generate\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/cancel|generate\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/retry)$/.test(config.url || '')
    || nativeDemoContextErrors.has(readProblemErrorCode(error?.response?.data)) || isTokenRevokedError(error) || isStalePermissionsError(error)) return undefined
  return config.url
}
/** Only this response interceptor can establish a definitive rejection for this exact request. */
export function isNativeDemoDraftRejection(error: unknown, url: string): boolean {
  return typeof error === 'object' && error !== null && nativeDemoDraftRejections.get(error) === url
}

type ManagedAxiosRequestConfig = InternalAxiosRequestConfig & {
  __idempotencyFingerprint?: string
}

type SubmitIdempotencyEntry = {
  key: string
  references: number
}

const inflightSubmitIdempotency = new Map<string, SubmitIdempotencyEntry>()

function buildSubmitIdempotencyFingerprint(
  config: InternalAxiosRequestConfig,
  idempotency: RequestIdempotencyOptions,
): string {
  const activeTenantId = shouldSuppressActiveTenantHeader(config)
    ? 'platform'
    : (getActiveTenantId() ?? 'anonymous')
  return createIdempotencyFingerprint({
    activeTenantId,
    baseURL: config.baseURL ?? null,
    method: (config.method ?? 'get').toUpperCase(),
    url: config.url ?? '',
    params: config.params ?? null,
    scope: idempotency.scope,
    payload: idempotency.payload ?? null,
  })
}

function acquireSubmitIdempotency(
  config: ManagedAxiosRequestConfig,
  idempotency: RequestIdempotencyOptions,
): string {
  const fingerprint = buildSubmitIdempotencyFingerprint(config, idempotency)
  const current = inflightSubmitIdempotency.get(fingerprint)
  if (current) {
    current.references += 1
    config.__idempotencyFingerprint = fingerprint
    return current.key
  }

  const key = createSubmitIdempotencyKey()
  inflightSubmitIdempotency.set(fingerprint, {
    key,
    references: 1,
  })
  config.__idempotencyFingerprint = fingerprint
  return key
}

function releaseSubmitIdempotency(config?: InternalAxiosRequestConfig) {
  const managedConfig = config as ManagedAxiosRequestConfig | undefined
  const fingerprint = managedConfig?.__idempotencyFingerprint
  if (!fingerprint) {
    return
  }

  const current = inflightSubmitIdempotency.get(fingerprint)
  if (!current) {
    delete managedConfig.__idempotencyFingerprint
    return
  }

  if (current.references <= 1) {
    inflightSubmitIdempotency.delete(fingerprint)
  } else {
    current.references -= 1
  }

  delete managedConfig.__idempotencyFingerprint
}

function normalizeRequestPath(url: unknown): string {
  if (typeof url !== 'string' || !url.trim()) {
    return ''
  }
  try {
    const base = typeof window !== 'undefined' ? window.location.origin : 'http://localhost'
    return new URL(url, base).pathname
  } catch {
    return url.split('?')[0] || ''
  }
}

function isSharedRuntimeApiPath(path: string, module: 'process' | 'scheduling'): boolean {
  const normalizedPath = path.startsWith('/api/') ? path.slice(4) : path
  if (module === 'process') {
    return normalizedPath === '/process' || normalizedPath.startsWith('/process/')
  }
  return normalizedPath === '/scheduling' || normalizedPath.startsWith('/scheduling/')
}

function shouldSuppressActiveTenantHeader(config: InternalAxiosRequestConfig): boolean {
  if (getLoginMode() === 'PLATFORM') {
    return true
  }

  const currentPath = router.currentRoute.value.path
  const requestPath = normalizeRequestPath(config.url)
  return (
    (isPlatformRuntimePath(currentPath, 'process') &&
      isSharedRuntimeApiPath(requestPath, 'process')) ||
    (isPlatformRuntimePath(currentPath, 'scheduling') &&
      isSharedRuntimeApiPath(requestPath, 'scheduling'))
  )
}

// 创建axios实例
const service: AxiosInstance = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '', // 默认同源；开发环境由 Vite 代理真实后端路径
  timeout: 5000, // 请求超时时间（5秒，缩短以快速检测后端不可用）
  headers: {
    'Content-Type': 'application/json',
  },
  withCredentials: true,
})

// 防抖：避免多个请求同时触发多次跳转

function readProblemErrorCode(data: unknown): string {
  if (!data || typeof data !== 'object') {
    return ''
  }
  const record = data as Record<string, unknown>
  const extensions = record.extensions && typeof record.extensions === 'object' ? record.extensions as Record<string, unknown> : {}
  const codes = [record.error, record.errorCode, record.code, extensions.error, extensions.errorCode, extensions.code]
    .filter(value => typeof value === 'string' || typeof value === 'number').map(value => String(value).trim().toLowerCase()).filter(Boolean)
  // A concrete runtime failure must not be hidden by a generic numeric code or Problem type.
  return codes.find(code => nativeDemoContextErrors.has(code)) || codes[0] || String(record.type || extensions.type || '').toLowerCase()
}

function isStalePermissionsError(error: any): boolean {
  const data = error?.response?.data
  const errorCode = readProblemErrorCode(data)
  const description = String(data?.error_description || data?.message || data?.detail || '')
  return /stale_permissions/i.test(`${errorCode} ${description}`)
}

function isTokenRevokedError(error: any): boolean {
  const data = error?.response?.data
  const errorCode = readProblemErrorCode(data)
  const description = String(data?.error_description || data?.message || data?.detail || '')
  return /token_revoked/i.test(`${errorCode} ${description}`)
}

function resolveCurrentBusinessRedirect(currentFullPath: string): string {
  const currentRoute = router.currentRoute.value
  if (currentRoute.path === '/bootstrap') {
    const redirect = currentRoute.query.redirect
    if (Array.isArray(redirect)) {
      return redirect[0] || '/'
    }
    return typeof redirect === 'string' && redirect ? redirect : '/'
  }
  return currentFullPath || '/'
}

// 请求拦截器
service.interceptors.request.use(
  async (config: InternalAxiosRequestConfig) => {
    // 在发送请求之前做些什么
    console.log('发送请求:', config.url, config.method)

    // 会话级业务关联 ID；不伪造标准 traceparent。
    const correlationId = getOrCreateCorrelationId()
    const requestId = generateRequestId()

    config.headers['X-Correlation-Id'] = correlationId
    // 客户端请求 ID 与服务端 requestId 分别保留。
    config.headers['X-Request-Id'] = requestId
    // Vue Web 只使用同源 HttpOnly Session。即使调用方误传，也绝不向浏览器请求注入 Bearer。
    delete config.headers.Authorization
    if (isUnsafeHttpMethod(config.method)) {
      const csrf = await ensureCsrfToken(config.baseURL || import.meta.env.VITE_API_BASE_URL || '')
      config.headers[csrf.headerName] = csrf.token
    }

    // 当前活动租户统一通过 X-Active-Tenant-Id 传输。
    const activeTenantId = shouldSuppressActiveTenantHeader(config) ? null : getActiveTenantId()
    if (activeTenantId) {
      config.headers['X-Active-Tenant-Id'] = activeTenantId
    }

    const idempotency = (config as TinyRequestConfig).idempotency
    if (idempotency) {
      if (idempotency.key) {
        config.headers['X-Idempotency-Key'] = idempotency.key
      } else if (idempotency.mode === 'submit') {
        config.headers['X-Idempotency-Key'] = acquireSubmitIdempotency(
          config as ManagedAxiosRequestConfig,
          idempotency,
        )
      } else {
        const headers = createIdempotencyHeaders(idempotency.scope, idempotency.payload)
        config.headers['X-Idempotency-Key'] = headers['X-Idempotency-Key']
      }
    }

    return config
  },
  (error) => {
    // 对请求错误做些什么
    console.error('请求错误:', error)
    return Promise.reject(error)
  },
)

// 响应拦截器
service.interceptors.response.use(
  (response: AxiosResponse) => {
    releaseSubmitIdempotency(response.config)
    if (response.headers['x-authorization-refreshed'] === 'true') requestAuthorizationRecheck()

    // 对响应数据做点什么
    const requestId = response.headers['x-request-id'] || response.headers['X-Request-Id']
    const traceId = response.headers['x-trace-id'] || response.headers['X-Trace-Id']

    // 记录 TRACE_ID 和 Request ID（可选：用于调试）
    if (import.meta.env.DEV) {
      console.log('收到响应:', response.config.url, response.status, {
        requestId,
        traceId,
      })
    }

    const { data } = response

    // 如果响应成功，直接返回数据
    if (response.status >= 200 && response.status < 300) {
      return data
    }

    // 如果响应失败，抛出错误
    return Promise.reject(new Error(data.message || '请求失败'))
  },
  async (error) => {
    releaseSubmitIdempotency(error.config)
    if (String(error.config?.url || '').split('?')[0] === '/self/security/operation-verification' && error.config?.method?.toLowerCase() === 'post') error.config.data = '[REDACTED]'
    if (error.config?.url === '/self/identity/password' && error.config.method?.toLowerCase() === 'post') {
      error.config.data = '[REDACTED]'
    }
    if (error.response?.status === 428 && requestOperationVerification(error.response?.data)) {
      const target = nativeDemoDraftTarget(error)
      if (target) nativeDemoDraftRejections.set(error, target)
      error.message = '请先完成敏感操作二次验证，随后再次确认提交'; return Promise.reject(error)
    }
    const verificationConfigUrl = String(error.config?.url || '').split('?')[0]
    const scopeSwitch = error.config?.method?.toLowerCase() === 'post'
      && ['/sys/users/current/active-scope', '/sys/users/current/active-scope/reauthenticate'].includes(verificationConfigUrl)
    if (scopeSwitch) {
      if (verificationConfigUrl.endsWith('/reauthenticate')) error.config.data = '[REDACTED]'
      const status = error.response?.status
      const code = error.response?.data?.code
      if ((status === 403 && ['TARGET_SCOPE_UNAVAILABLE', 'TARGET_VERIFICATION_FAILED'].includes(code))
        || (status === 409 && code === 'TARGET_REAUTHENTICATION_REQUIRED')
        || !error.response || status >= 500) {
        return Promise.reject(error)
      }
    }
    if (error.config?.operationVerificationConfigErrorsLocally === true && /^\/sys\/api-endpoints\/[1-9][0-9]*\/operation-verification$/.test(verificationConfigUrl) && ['get', 'put'].includes(String(error.config?.method).toLowerCase()) && error.response?.status !== 401) {
      error.message = extractErrorFromAxios(error, '二次验证配置请求失败')
      return Promise.reject(error)
    }
    const verificationUrl = String(error.config?.url || '').split('?')[0]
    if (error.config?.operationVerificationErrorsLocally === true && verificationUrl === '/self/security/operation-verification' && ['get', 'post', 'delete'].includes(String(error.config?.method).toLowerCase()) && error.response?.status !== 401) {
      error.message = extractErrorFromAxios(error, '验证失败')
      return Promise.reject(error)
    }
    if (error.response?.headers?.['x-authorization-refreshed'] === 'true') requestAuthorizationRecheck()
    if (error.response?.status === 409 && readProblemErrorCode(error.response?.data) === 'authorization_refresh_required') {
      requestAuthorizationRecheck()
      return Promise.reject(error)
    }

    const nativeResultConfig = error?.config as TinyRequestConfig | undefined
    const localNativeResult = nativeResultConfig?.nativeDemoResultErrorsLocally === true && nativeResultConfig.method?.toLowerCase() === 'get'
      && /^\/demo\/export-usage\/(?:commands\/(?:create|update)\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/result|(?:reserve\/generate|generate)\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/.test(nativeResultConfig.url || '')
    if (localNativeResult && [400, 403, 404, 408, 409, 429, 500, 502, 503, 504].includes(error.response?.status)
      && !nativeDemoContextErrors.has(readProblemErrorCode(error.response?.data)) && !isTokenRevokedError(error) && !isStalePermissionsError(error)) {
      error.message = extractErrorFromAxios(error, '原保存结果尚未确认，当前草稿已保留')
      return Promise.reject(error)
    }

    if (isDeniedDemoListAfterCreate(error)) return Promise.reject(error)
    const nativeDemoTarget = nativeDemoDraftTarget(error)
    if (nativeDemoTarget && nativeDemoTarget.includes('generate') && [404, 408, 429, 500, 502, 503, 504].includes(error.response?.status)) {
      error.message = extractErrorFromAxios(error, '本次生成请求已保留，正在核对提交结果。')
      return Promise.reject(error)
    }
    if (nativeDemoTarget && [400, 403, 409].includes(error.response?.status)) {
      nativeDemoDraftRejections.set(error, nativeDemoTarget)
      error.message = extractErrorFromAxios(error, '保存未完成，当前草稿已保留')
      return Promise.reject(error)
    }

    const resourceWriteUrl = String(error.config?.url || '').split('?')[0]
    const resourceWriteMethod = String(error.config?.method || '').toLowerCase()
    if (((resourceWriteUrl === '/self/identity/password' && resourceWriteMethod === 'post')
        || (resourceWriteUrl === '/self/identity/credential' && resourceWriteMethod === 'get'))
      && [400, 403, 409].includes(error.response?.status)
      && !nativeDemoContextErrors.has(readProblemErrorCode(error.response?.data))
      && !isTokenRevokedError(error) && !isStalePermissionsError(error)) {
      return Promise.reject(error)
    }
    const tenantProfileEdit = (resourceWriteMethod === 'get' && /^\/sys\/users\/[1-9]\d*\/profile\/edit$/.test(resourceWriteUrl))
      || (resourceWriteMethod === 'put' && /^\/sys\/users\/[1-9]\d*\/profile$/.test(resourceWriteUrl))
    if (tenantProfileEdit && [403, 409].includes(error.response?.status)
      && !isTokenRevokedError(error) && !isStalePermissionsError(error)
      && !nativeDemoContextErrors.has(readProblemErrorCode(error.response?.data))) {
      error.message = extractErrorFromAxios(error, '无法编辑该用户资料，请核对权限或重新读取')
      return Promise.reject(error)
    }
    const membershipWrite = /^\/sys\/tenant-memberships\/(?:join|invitations(?:\/accept)?|(?:[1-9][0-9]{0,18}|batch)\/(?:suspend|resume|remove))$/.test(resourceWriteUrl)
    if (membershipWrite
      && resourceWriteMethod === 'post'
      && [400, 403, 409].includes(error.response?.status)
      && !isTokenRevokedError(error) && !isStalePermissionsError(error)
      && !['missing_tenant', 'invalid_tenant', 'invalid_scope', 'tenant_unavailable'].includes(readProblemErrorCode(error.response?.data))) {
      error.message = extractErrorFromAxios(error, resourceWriteUrl.endsWith('/invitations/accept')
        ? '无法接受该邀请，请核对邀请编号'
        : '成员操作未完成，请核对当前权限及成员状态')
      return Promise.reject(error)
    }
    const resourceWriteTarget = /^\/sys\/(?:menus|ui-actions|api-endpoints)(?:\/[1-9][0-9]*(?:\/(?:requirements|api-dependencies|sort))?)?$/.test(resourceWriteUrl)
    if (error.config?.resourceWriteErrorsLocally === true && resourceWriteTarget
      && ['post', 'put', 'delete'].includes(resourceWriteMethod)
      && [400, 403].includes(error.response?.status)
      && !['missing_tenant', 'invalid_tenant', 'invalid_scope', 'tenant_unavailable'].includes(error.response?.data?.error)) {
      error.message = extractErrorFromAxios(error, '保存未完成，当前草稿已保留')
      return Promise.reject(error)
    }

    if (error.config?.workloadScopeLookupErrorsLocally === true
      && String(error.config?.url || '').split('?')[0] === '/sys/tenants'
      && String(error.config?.method).toLowerCase() === 'get'
      && error.response?.status === 403
      && !['missing_tenant', 'invalid_tenant', 'invalid_scope', 'tenant_unavailable'].includes(error.response?.data?.error)) return Promise.reject(error)

    if (error.config?.policyPublicationReadErrorsLocally === true
      && String(error.config?.url || '').split('?')[0] === '/platform/policies/proposals'
      && String(error.config?.method).toLowerCase() === 'get' && error.response?.status === 403
      && !['missing_tenant', 'invalid_tenant', 'invalid_scope', 'tenant_unavailable'].includes(error.response?.data?.error)) return Promise.reject(error)

    const policyWriteUrl = String(error.config?.url || '').split('?')[0]
    const policyWriteStatus = error.response?.status
    if (error.config?.policyPublicationWriteErrorsLocally === true
      && /^\/platform\/(?:policies\/proposals(?:\/[^/]+\/approve)?|workload-sources\/(?:proposals(?:\/[^/]+\/approve)?|revoke))$/.test(policyWriteUrl)
      && String(error.config?.method).toLowerCase() === 'post'
      && [400, 403, 409, 429].includes(policyWriteStatus)
      && !['missing_tenant', 'invalid_tenant', 'invalid_scope', 'tenant_unavailable'].includes(error.response?.data?.error)) {
      error.message = extractErrorFromAxios(error, '配置提案或审批未完成，请保留草稿并核对当前版本与权限')
      return Promise.reject(error)
    }

    // 对响应错误做点什么
    console.error('响应错误:', error)

    // 获取当前路径和来源信息（若当前已在异常页则不传 from，避免 400/403/404 之间链式传递）
    const currentPath = router.currentRoute.value.path
    const currentFullPath = router.currentRoute.value.fullPath
    const isExceptionPath = currentPath.startsWith('/exception/')
    // 使用 fullPath 保留 query（如 ?id=1），保证返回时编辑页能正确打开；优先用当前页（发生错误的页面）作为 from
    const fromPath = currentPath !== '/login' ? currentFullPath : null
    const referer = isExceptionPath ? null : fromPath || document.referrer || null

    // 构建错误信息查询参数
    const buildErrorQuery = (path: string, message?: string) => {
      const params = new URLSearchParams()
      if (referer) params.set('from', referer)
      if (path) params.set('path', path)
      if (message) params.set('message', message)
      const query = params.toString()
      return query ? `?${query}` : ''
    }

    // 处理401未授权错误
    if (error.response?.status === 401) {
      const requestUrl = error.config?.url || 'unknown'
      const traceId =
        error.response?.headers?.['x-trace-id'] ||
        error.response?.headers?.['X-Trace-Id'] ||
        null
      if (isStalePermissionsError(error)) {
        const message =
          error.response?.data?.error_description ||
          error.response?.data?.message ||
          '授权快照已过期，请重新恢复登录态'
        dispatchAuthorizationRuntimeReset('stale_permissions', {
          message,
          traceId,
        })
        if (currentPath !== '/login') {
          await router.replace({
            path: '/login',
            query: {
              redirect: resolveCurrentBusinessRedirect(currentFullPath),
              error: 'stale_permissions',
              message,
              traceId: traceId || undefined,
            },
          })
        }
        return Promise.reject(error)
      }

      if (isTokenRevokedError(error)) {
        const message =
          error.response?.data?.error_description ||
          error.response?.data?.message ||
          '登录安全状态已变更，请重新登录'
        dispatchAuthorizationRuntimeReset('unauthorized', {
          message,
          traceId,
        })
        if (currentPath !== '/login') {
          await router.replace({
            path: '/login',
            query: {
              redirect: resolveCurrentBusinessRedirect(currentFullPath),
              error: 'token_revoked',
              message,
              traceId: traceId || undefined,
            },
          })
        }
        return Promise.reject(error)
      }

      dispatchAuthorizationRuntimeReset('unauthorized', {
        message: '接口返回 401，清理授权运行态',
        traceId,
      })
      console.log('[401] axios 拦截器检测到 401 错误，URL:', requestUrl)

      // 记录持久化日志（避免302跳转清空控制台）
      persistentLogger.warn(
        '[401] axios 拦截器检测到 401 错误',
        {
          url: requestUrl,
          method: error.config?.method,
          headers: error.config?.headers,
          timestamp: new Date().toISOString(),
        },
        requestUrl,
        401,
      )

      // ⚠️ 重要：先跳转到 401 页面，不要先调用 logout()
      // 因为 logout() 会触发 window.location.href，会覆盖我们的跳转
      // 只在当前路由不是 /login 或 /exception/401 时跳转，避免死循环
      console.log('[401] 当前路径:', currentPath)
      if (
        currentPath !== '/login' &&
        currentPath !== '/exception/401'
      ) {
        console.log('[401] 跳转到 401 页面（认证状态将在 401 页面中清理）')

        // 延迟跳转，给时间查看日志（开发环境）
        if (import.meta.env.DEV) {
          await new Promise((resolve) => setTimeout(resolve, 100))
        }

        // 使用 window.location 跳转，与 fetchWithCorrelationId 保持一致
        // 注意：不要在这里调用 logout()，因为它会覆盖这个跳转
        // logout() 会在 401 页面加载后由页面自己处理
        const errorMessage = error.response?.data?.message || '未授权访问'
        const params = new URLSearchParams()
        if (referer) params.set('from', referer)
        if (requestUrl) params.set('path', requestUrl)
        if (errorMessage) params.set('message', errorMessage)
        if (traceId) params.set('traceId', traceId)
        const query = params.toString()
        window.location.href = `/exception/401${query ? `?${query}` : ''}`
      } else {
        console.log('[401] 已在目标页面，跳过跳转')
        // 如果已经在 401 页面，可以安全地调用 logout
        try {
          await logout()
        } catch (error) {
          console.error('[401] 注销失败:', error)
        }
      }
      return Promise.reject(error)
    }

    const dashboardMetricsRead = error.config?.dashboardMetricsErrorsLocally === true
      && error.config.method?.toLowerCase() === 'get'
      && (error.config.url === '/metrics/idempotent' || error.config.url === '/metrics/idempotent/top-keys')
    if (dashboardMetricsRead && !nativeDemoContextErrors.has(readProblemErrorCode(error.response?.data))
      && !isStalePermissionsError(error) && !isTokenRevokedError(error)) {
      return Promise.reject(error)
    }

    // 只展示服务端返回的实际 traceId，不用会话 correlationId 冒充。
    const getTraceId = (): string | null => {
      // 尝试从响应头获取 traceId
      const responseTraceId =
        error.response?.headers?.['x-trace-id'] ||
        error.response?.headers?.['X-Trace-Id']
      if (responseTraceId) {
        return responseTraceId
      }
      // 会话 correlationId 不是失败请求的实际 traceId。
      return null
    }

    // 处理400请求错误
    if (error.response?.status === 400) {
      const navigationConfig = error.config as TinyRequestConfig | undefined
      if (navigationConfig?.navigationGrantWriteForbiddenLocally === true
        && navigationConfig.method?.toLowerCase() === 'put'
        && /^\/sys\/roles\/[1-9][0-9]{0,18}\/navigation-grants$/.test(navigationConfig.url || '')) return Promise.reject(error)

      const requestUrl = error.config?.url || currentPath
      const problemError = readProblemErrorCode(error.response?.data)
      const problemDescription = error.response?.data?.error_description
      if (problemError === 'missing_tenant') {
        console.warn('[400] missing_tenant，清理本地租户上下文并跳转登录页')
        dispatchAuthorizationRuntimeReset('missing_tenant', {
          message: typeof problemDescription === 'string' ? problemDescription : '租户上下文缺失',
          traceId: getTraceId(),
        })
        clearTenantContext()
        if (currentPath !== '/login') {
          router.push({
            path: '/login',
            query: {
              redirect: currentFullPath || '/',
              error: typeof problemDescription === 'string' ? problemDescription : 'missing_tenant',
            },
          })
        }
        return Promise.reject(error)
      }

      const config = error.config as TinyRequestConfig | undefined
      if (config?.roleApprovalPrecheckErrorsLocally === true
        && config.url === '/platform/role-assignment-requests/precheck'
        && config.method?.toLowerCase() === 'post') return Promise.reject(error)

      const errorMessage =
        error.response?.data?.message || error.response?.data?.detail || '请求参数错误或格式不正确'
      const traceId = getTraceId()
      console.log(
        '[400] 检测到 400 错误，URL:',
        requestUrl,
        'Message:',
        errorMessage,
        'TraceId:',
        traceId,
      )

      if (currentPath !== '/exception/400') {
        router.push({
          path: '/exception/400',
          query: {
            from: referer || undefined,
            path: requestUrl,
            message: errorMessage,
            traceId: traceId || undefined,
          },
        })
      }
      return Promise.reject(error)
    }

    const localRoleAuthorizationRecheck = error.config?.roleAuthorizationRecheckErrorsLocally === true
      && error.config?.method?.toLowerCase() === 'get'
      && /^\/sys\/roles\/[1-9][0-9]{0,18}\/(?:navigation-grants|permissions)$/.test(error.config?.url || '')
    const localRoleApprovalOptions = error.config?.roleApprovalOptionsErrorsLocally === true
      && error.config?.method?.toLowerCase() === 'get'
      && (error.config?.url === '/platform/roles/options' || error.config?.url === '/platform/users/reference-options')
    if (error.config?.roleGrantDetailTemporaryErrorsLocally === true
      && error.config?.method?.toLowerCase() === 'get'
      && /^\/sys\/roles\/[1-9][0-9]{0,18}\/permission-grants\/[1-9][0-9]{0,18}$/.test(error.config?.url || '')
      && [500, 502, 503, 504].includes(error.response?.status ?? 0)) {
      return Promise.reject(error)
    }
    if ((localRoleAuthorizationRecheck || localRoleApprovalOptions)
      && [403, 500, 502, 503, 504].includes(error.response?.status ?? 0)) {
      return Promise.reject(error)
    }

    // 处理403禁止访问错误
    if (error.response?.status === 403) {
      const config = error.config as TinyRequestConfig | undefined
      if (config?.navigationGrantWriteForbiddenLocally === true
        && config.method?.toLowerCase() === 'put'
        && /^\/sys\/roles\/[1-9][0-9]{0,18}\/navigation-grants$/.test(config.url || '')) return Promise.reject(error)
      if (config?.permissionGrantWriteForbiddenLocally === true
        && config.method?.toLowerCase() === 'put'
        && /^\/sys\/roles\/[1-9][0-9]{0,18}\/permission-grants$/.test(config.url || '')) return Promise.reject(error)
      const localProjection = config?.uiProjectionForbiddenLocally === true
        && config.url === '/sys/navigation/ui-actions'
      const localGovernance = config?.numberingGovernanceForbiddenLocally === true
        && (config.url === '/sys/numbering/governance/quota'
          || config.url === '/sys/numbering/governance/template-diff')
      const localRoleQueue = config?.roleApprovalQueueForbiddenLocally === true
        && config.url === '/platform/role-assignment-requests'
      if ((localProjection || localGovernance || localRoleQueue) && config?.method?.toLowerCase() === 'get') {
        return Promise.reject(error)
      }
      if (config?.roleApprovalPrecheckErrorsLocally === true
        && config.url === '/platform/role-assignment-requests/precheck'
        && config.method?.toLowerCase() === 'post') return Promise.reject(error)
      if (config?.roleApprovalDecisionForbiddenLocally === true
        && config.method?.toLowerCase() === 'post'
        && /^\/platform\/role-assignment-requests\/[1-9][0-9]{0,18}\/approve$/.test(config.url || '')) return Promise.reject(error)
      if (config?.roleApprovalSubmitForbiddenLocally === true
        && config.url === '/platform/role-assignment-requests'
        && config.method?.toLowerCase() === 'post') return Promise.reject(error)
      const requestUrl = error.config?.url || currentPath
      const errorMessage =
        error.response?.data?.message || error.response?.data?.detail || '没有权限访问该资源'
      const traceId = getTraceId()
      console.log(
        '[403] 检测到 403 错误，URL:',
        requestUrl,
        'Message:',
        errorMessage,
        'TraceId:',
        traceId,
      )

      if (currentPath !== '/exception/403') {
        router.push({
          path: '/exception/403',
          query: {
            from: referer || undefined,
            path: requestUrl,
            message: errorMessage,
            traceId: traceId || undefined,
          },
        })
      }
      return Promise.reject(error)
    }

    if (error.response?.status === 404 && error.config?.method?.toLowerCase() === 'get'
      && /^\/demo\/export-usage\/[1-9][0-9]*\?approvalInstanceId=[A-Za-z0-9_-]{1,64}$/.test(error.config.url || '')) {
      return Promise.reject(error)
    }

    // 处理404未找到错误
    if (error.response?.status === 404) {
      const requestUrl = error.config?.url || currentPath
      const errorMessage =
        error.response?.data?.message || error.response?.data?.detail || '请求的资源不存在'
      const traceId = getTraceId()
      console.log(
        '[404] 检测到 404 错误，URL:',
        requestUrl,
        'Message:',
        errorMessage,
        'TraceId:',
        traceId,
      )

      if (currentPath !== '/exception/404') {
        router.push({
          path: '/exception/404',
          query: {
            from: referer || undefined,
            path: requestUrl,
            message: errorMessage,
            traceId: traceId || undefined,
          },
        })
      }
      return Promise.reject(error)
    }

    const localExportDownload = error.config?.nativeExportDownloadErrorsLocally === true
      && error.config?.method?.toLowerCase() === 'get'
      && /^\/export\/task\/[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\/download$/.test(error.config.url || '')
    if (localExportDownload && [500, 502, 503, 504].includes(error.response?.status ?? 0)) {
      return Promise.reject(error)
    }

    // 处理500服务器错误
    if (error.response?.status === 500) {
      const requestUrl = error.config?.url || currentPath
      let problem = error.response.data
      if (problem instanceof Blob && problem.type.split(';')[0] === 'application/problem+json'
        && problem.size <= 65_536) {
        try {
          problem = JSON.parse(await problem.text())
        } catch {
          problem = undefined
        }
      }
      const errorMessage = problem?.message || problem?.detail || '服务器内部错误'
      const traceId = getTraceId() || (typeof problem?.traceId === 'string' ? problem.traceId : null)
      console.error(
        '[500] 检测到 500 错误，URL:',
        requestUrl,
        'Message:',
        errorMessage,
        'TraceId:',
        traceId,
      )

      if (currentPath !== '/exception/500') {
        router.push({
          path: '/exception/500',
          query: {
            from: referer || undefined,
            path: requestUrl,
            message: errorMessage,
            traceId: traceId || undefined,
          },
        })
      }
      return Promise.reject(error)
    }

    const optionalProjection = error.config?.uiProjectionForbiddenLocally === true
      && error.config?.url === '/sys/navigation/ui-actions'
      && error.config?.method?.toLowerCase() === 'get'
    // A background presentation refresh must not navigate away from a command draft.
    // Authentication failures have already taken their normal login/revocation path.
    // The projection consumer rejects this error and clears all visible action keys.
    // 处理503服务不可用错误（例如当前运行环境未启用某个可选能力）
    if ([502, 503, 504].includes(error.response?.status ?? 0)) {
      if (optionalProjection) return Promise.reject(error)
      const requestUrl = error.config?.url || currentPath
      const errorMessage =
        error.response?.data?.message || error.response?.data?.detail || '服务暂时不可用'
      const traceId = getTraceId()
      console.error(
        '[服务不可用] HTTP状态:', error.response?.status, 'URL:',
        requestUrl,
        'Message:',
        errorMessage,
        'TraceId:',
        traceId,
      )

      if (!currentPath.startsWith('/exception/')) {
        router.push({
          path: '/exception/503',
          query: {
            ...(error.response?.status === 503 ? {} : { status: String(error.response?.status) }),
            from: referer || undefined,
            path: requestUrl,
            message: errorMessage,
            traceId: traceId || undefined,
          },
        })
      }
      return Promise.reject(error)
    }

    if (!error.response) {
      const xhrAborted = error.code === 'ECONNABORTED' && error.message === 'Request aborted'
      if (error.code === 'ERR_CANCELED' || xhrAborted || isAbortError(error)) return Promise.reject(error)
      const failure = classifyServiceThrownError(error).code
      if (failure === 'timeout' || failure === 'network_error') {
        if (nativeDemoTarget?.includes('generate')) {
          error.message = '本次生成请求已保留，正在核对提交结果。'
          return Promise.reject(error)
        }
        const localTimeout = failure === 'timeout' && error.config?.readTimeoutLocally === true
          && error.config.method?.toLowerCase() === 'get'
        if (localTimeout || optionalProjection || localRoleAuthorizationRecheck || localRoleApprovalOptions || localNativeResult) {
          return Promise.reject(error)
        }
        const current = router.currentRoute.value
        if (!current.path.startsWith('/exception/') && current.path !== '/bootstrap' && current.path !== '/login') {
          const reason = failure === 'timeout' ? 'timeout' : 'connection'
          void router.replace({ path: '/exception/503', query: { redirect: current.fullPath, reason } })
        }
        return Promise.reject(error)
      }
    }

    // 处理 409 冲突错误（资源冲突、资源已存在等）
    if (error.response?.status === 409) {
      const errorInfo = extractErrorInfo(error)
      const requestUrl = error.config?.url || currentPath
      const traceId = getTraceId()

      console.warn(
        '[409] 检测到冲突错误，Code:',
        errorInfo.code,
        'Detail:',
        errorInfo.message,
        'TraceId:',
        traceId,
      )

      // 根据错误码进行不同处理
      // 40904: RESOURCE_ALREADY_EXISTS - 资源已存在
      // 40903: RESOURCE_CONFLICT - 资源冲突（如：有子资源、循环引用等）
      // 40901: IDEMPOTENT_CONFLICT - 幂等性冲突

      // 注意：409 错误通常不需要跳转到错误页面，而是显示提示信息
      // 将解析后的错误消息设置到 error 对象上，方便调用方使用
      const errorMessage = extractErrorFromAxios(error, '操作失败')
      error.message = errorMessage
      error.errorInfo = errorInfo

      return Promise.reject(error)
    }

    // 处理其他错误
    // 统一使用 Problem 解析工具提取错误消息
    const errorMessage = extractErrorFromAxios(error, '网络错误')
    error.message = errorMessage
    error.errorInfo = extractErrorInfo(error)
    console.error('请求失败:', errorMessage)

    return Promise.reject(error)
  },
)

// 封装请求方法
const request = {
  get<T = any>(url: string, config?: TinyRequestConfig): Promise<T> {
    return service.get(url, config) as unknown as Promise<T>
  },

  post<T = any>(url: string, data?: any, config?: TinyRequestConfig): Promise<T> {
    return service.post(url, data, config) as unknown as Promise<T>
  },

  put<T = any>(url: string, data?: any, config?: TinyRequestConfig): Promise<T> {
    return service.put(url, data, config) as unknown as Promise<T>
  },

  delete<T = any>(url: string, config?: TinyRequestConfig): Promise<T> {
    return service.delete(url, config) as unknown as Promise<T>
  },

  patch<T = any>(url: string, data?: any, config?: TinyRequestConfig): Promise<T> {
    return service.patch(url, data, config) as unknown as Promise<T>
  },
}

export default request
