import type { InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

type RequestFulfilled = (config: InternalAxiosRequestConfig) => Promise<InternalAxiosRequestConfig>
type ResponseFulfilled = (response: any) => any
type ResponseRejected = (error: any) => Promise<any>

const axiosState = vi.hoisted(() => {
  const service = {
    interceptors: {
      request: {
        use: vi.fn(),
      },
      response: {
        use: vi.fn(),
      },
    },
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
    patch: vi.fn(),
  }

  return {
    service,
    create: vi.fn(() => service),
    requestFulfilled: undefined as RequestFulfilled | undefined,
    responseFulfilled: undefined as ResponseFulfilled | undefined,
    responseRejected: undefined as ResponseRejected | undefined,
  }
})

const mocks = vi.hoisted(() => ({
  getAccessToken: vi.fn(),
  refreshAccessTokenOnce: vi.fn(),
  logout: vi.fn(),
  routerPush: vi.fn(),
  routerReplace: vi.fn(),
  getOrCreateCorrelationId: vi.fn(),
  generateRequestId: vi.fn(),
  getCurrentCorrelationId: vi.fn(),
  clearTenantContext: vi.fn(),
  getActiveTenantId: vi.fn(),
  getLoginMode: vi.fn(),
  getTenantId: vi.fn(),
  syncTenantContextFromAccessToken: vi.fn(),
  createIdempotencyHeaders: vi.fn(),
  createIdempotencyFingerprint: vi.fn(),
  createSubmitIdempotencyKey: vi.fn(),
  extractErrorFromAxios: vi.fn(),
  extractErrorInfo: vi.fn(),
  persistentWarn: vi.fn(),
  ensureCsrfToken: vi.fn(),
  currentRouteValue: {
    path: '/dashboard',
    fullPath: '/dashboard?tab=security',
    query: {} as Record<string, unknown>,
  },
}))

vi.mock('axios', () => {
  axiosState.service.interceptors.request.use.mockImplementation((fulfilled: RequestFulfilled) => {
    axiosState.requestFulfilled = fulfilled
    return 0
  })
  axiosState.service.interceptors.response.use.mockImplementation(
    (_fulfilled: unknown, rejected: ResponseRejected) => {
      axiosState.responseFulfilled = _fulfilled as ResponseFulfilled
      axiosState.responseRejected = rejected
      return 0
    },
  )

  return {
    default: {
      create: axiosState.create,
    },
    create: axiosState.create,
  }
})

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    getAccessToken: mocks.getAccessToken,
  }),
  refreshAccessTokenOnce: mocks.refreshAccessTokenOnce,
  logout: mocks.logout,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/config', () => ({
  authRuntimeConfig: { sessionOnly: true },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/csrf', () => ({
  isUnsafeHttpMethod: (method?: string) =>
    !['GET', 'HEAD', 'OPTIONS', 'TRACE'].includes((method || 'GET').toUpperCase()),
  ensureCsrfToken: mocks.ensureCsrfToken,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/navigation', () => ({
  default: {
    currentRoute: {
      value: mocks.currentRouteValue,
    },
    push: mocks.routerPush,
    replace: mocks.routerReplace,
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/correlationId', () => ({
  getOrCreateCorrelationId: mocks.getOrCreateCorrelationId,
  generateRequestId: mocks.generateRequestId,
  getCurrentCorrelationId: mocks.getCurrentCorrelationId,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  clearTenantContext: mocks.clearTenantContext,
  getActiveTenantId: mocks.getActiveTenantId,
  getLoginMode: mocks.getLoginMode,
  getTenantId: mocks.getTenantId,
  syncTenantContextFromAccessToken: mocks.syncTenantContextFromAccessToken,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/idempotency', () => ({
  createIdempotencyHeaders: mocks.createIdempotencyHeaders,
  createIdempotencyFingerprint: mocks.createIdempotencyFingerprint,
  createSubmitIdempotencyKey: mocks.createSubmitIdempotencyKey,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/problemParser', () => ({
  extractErrorFromAxios: mocks.extractErrorFromAxios,
  extractErrorInfo: mocks.extractErrorInfo,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => ({
  persistentLogger: {
    warn: mocks.persistentWarn,
  },
}))

describe('request.ts interceptors', () => {
  beforeEach(async () => {
    vi.resetModules()
    vi.clearAllMocks()
    axiosState.requestFulfilled = undefined
    axiosState.responseFulfilled = undefined
    axiosState.responseRejected = undefined
    mocks.getAccessToken.mockResolvedValue('access-token')
    mocks.ensureCsrfToken.mockResolvedValue({
      token: 'csrf-token',
      parameterName: '_csrf',
      headerName: 'X-XSRF-TOKEN',
    })
    mocks.refreshAccessTokenOnce.mockResolvedValue(false)
    mocks.getOrCreateCorrelationId.mockReturnValue('trace-id')
    mocks.generateRequestId.mockReturnValue('request-id')
    mocks.getCurrentCorrelationId.mockReturnValue('trace-current')
    mocks.getActiveTenantId.mockReturnValue('101')
    mocks.getLoginMode.mockReturnValue('TENANT')
    mocks.getTenantId.mockReturnValue('101')
    mocks.createIdempotencyHeaders.mockReturnValue({ 'X-Idempotency-Key': 'idem-key' })
    mocks.createIdempotencyFingerprint.mockImplementation((value: unknown) => JSON.stringify(value))
    mocks.createSubmitIdempotencyKey.mockReturnValue('submit-key')
    mocks.extractErrorFromAxios.mockReturnValue('conflict')
    mocks.extractErrorInfo.mockReturnValue({ code: 40903, message: 'conflict', status: 409 })
    mocks.currentRouteValue.path = '/dashboard'
    mocks.currentRouteValue.fullPath = '/dashboard?tab=security'
    mocks.currentRouteValue.query = {}

    await import('@tiny-platform/ui-infrastructure/utils/request')
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('should use the HttpOnly session and omit bearer authorization', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    expect(fulfilled).toBeTypeOf('function')

    const config = await fulfilled!({
      headers: {} as any,
      url: '/api/secure',
      method: 'get',
    } as InternalAxiosRequestConfig)

    expect(config.headers['X-Correlation-Id']).toBe('trace-id')
    expect(config.headers['X-Trace-Id']).toBeUndefined()
    expect(config.headers['X-Request-Id']).toBe('request-id')
    expect(config.headers.Authorization).toBeUndefined()
    expect(config.headers['X-Active-Tenant-Id']).toBe('101')
    expect(mocks.getAccessToken).not.toHaveBeenCalled()
    expect(mocks.syncTenantContextFromAccessToken).not.toHaveBeenCalled()
  })

  it('should not inject tenant headers for platform workflow runtime requests', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    expect(fulfilled).toBeTypeOf('function')

    mocks.getActiveTenantId.mockReturnValue('101')
    mocks.currentRouteValue.path = '/platform/process'
    mocks.currentRouteValue.fullPath = '/platform/process'
    mocks.currentRouteValue.query = {}

    const config = await fulfilled!({
      headers: {} as any,
      url: '/process/definitions',
      method: 'get',
    } as InternalAxiosRequestConfig)

    expect(config.headers['X-Active-Tenant-Id']).toBeUndefined()
  })

  it('should not inject tenant headers in platform login mode even when stale tenant remains', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    expect(fulfilled).toBeTypeOf('function')

    mocks.getLoginMode.mockReturnValue('PLATFORM')
    mocks.getActiveTenantId.mockReturnValue('101')

    const config = await fulfilled!({
      headers: {} as any,
      url: '/sys/users/current',
      method: 'get',
    } as InternalAxiosRequestConfig)

    expect(config.headers['X-Active-Tenant-Id']).toBeUndefined()
  })

  it('should inject idempotency header when config declares idempotency', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    expect(fulfilled).toBeTypeOf('function')

    const config = await fulfilled!({
      headers: {} as any,
      url: '/sys/users',
      method: 'post',
      idempotency: {
        scope: 'sys-users:create',
        payload: { username: 'alice' },
      },
    } as InternalAxiosRequestConfig)

    expect(mocks.createIdempotencyHeaders).toHaveBeenCalledWith('sys-users:create', {
      username: 'alice',
    })
    expect(config.headers['X-Idempotency-Key']).toBe('idem-key')
    expect(config.headers['X-XSRF-TOKEN']).toBe('csrf-token')
  })

  it('should reuse submit-mode key while duplicate requests are in flight and rotate after completion', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    const responseFulfilled = axiosState.service.interceptors.response.use.mock.calls[0]?.[0] as
      | ResponseFulfilled
      | undefined
    expect(fulfilled).toBeTypeOf('function')
    expect(responseFulfilled).toBeTypeOf('function')

    mocks.createSubmitIdempotencyKey
      .mockReturnValueOnce('submit-key-1')
      .mockReturnValueOnce('submit-key-2')

    const firstConfig = await fulfilled!({
      headers: {} as any,
      url: '/process/start',
      method: 'post',
      params: { processKey: 'demo' },
      idempotency: {
        scope: 'process-instance:start:demo',
        payload: { processKey: 'demo', variables: { orderId: 'A-1' } },
        mode: 'submit',
      },
    } as InternalAxiosRequestConfig)

    const secondConfig = await fulfilled!({
      headers: {} as any,
      url: '/process/start',
      method: 'post',
      params: { processKey: 'demo' },
      idempotency: {
        scope: 'process-instance:start:demo',
        payload: { processKey: 'demo', variables: { orderId: 'A-1' } },
        mode: 'submit',
      },
    } as InternalAxiosRequestConfig)

    expect(mocks.createIdempotencyHeaders).not.toHaveBeenCalled()
    expect(mocks.createSubmitIdempotencyKey).toHaveBeenCalledTimes(1)
    expect(firstConfig.headers['X-Idempotency-Key']).toBe('submit-key-1')
    expect(secondConfig.headers['X-Idempotency-Key']).toBe('submit-key-1')

    responseFulfilled!({
      status: 200,
      data: { ok: true },
      headers: {},
      config: firstConfig,
    })
    responseFulfilled!({
      status: 200,
      data: { ok: true },
      headers: {},
      config: secondConfig,
    })

    const thirdConfig = await fulfilled!({
      headers: {} as any,
      url: '/process/start',
      method: 'post',
      params: { processKey: 'demo' },
      idempotency: {
        scope: 'process-instance:start:demo',
        payload: { processKey: 'demo', variables: { orderId: 'A-1' } },
        mode: 'submit',
      },
    } as InternalAxiosRequestConfig)

    expect(mocks.createSubmitIdempotencyKey).toHaveBeenCalledTimes(2)
    expect(thirdConfig.headers['X-Idempotency-Key']).toBe('submit-key-2')
  })

  it('should rotate submit-mode key after an error response releases the in-flight entry', async () => {
    const fulfilled = axiosState.service.interceptors.request.use.mock.calls[0]?.[0] as
      | RequestFulfilled
      | undefined
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(fulfilled).toBeTypeOf('function')
    expect(rejected).toBeTypeOf('function')

    mocks.createSubmitIdempotencyKey
      .mockReturnValueOnce('submit-key-1')
      .mockReturnValueOnce('submit-key-2')

    const firstConfig = await fulfilled!({
      headers: {} as any,
      url: '/scheduling/chain/3/trigger',
      method: 'post',
      params: { triggeredBy: 'alice' },
      idempotency: {
        scope: 'scheduling-chain:trigger:3',
        payload: { chainId: 3, triggeredBy: 'alice' },
        mode: 'submit',
      },
    } as InternalAxiosRequestConfig)

    const duplicateError = {
      response: {
        status: 409,
        data: {
          title: 'duplicate',
        },
        headers: {},
      },
      config: firstConfig,
      message: 'original',
    }

    await expect(rejected!(duplicateError)).rejects.toBe(duplicateError)

    const secondConfig = await fulfilled!({
      headers: {} as any,
      url: '/scheduling/chain/3/trigger',
      method: 'post',
      params: { triggeredBy: 'alice' },
      idempotency: {
        scope: 'scheduling-chain:trigger:3',
        payload: { chainId: 3, triggeredBy: 'alice' },
        mode: 'submit',
      },
    } as InternalAxiosRequestConfig)

    expect(mocks.createSubmitIdempotencyKey).toHaveBeenCalledTimes(2)
    expect(firstConfig.headers['X-Idempotency-Key']).toBe('submit-key-1')
    expect(secondConfig.headers['X-Idempotency-Key']).toBe('submit-key-2')
  })

  it('should redirect to login and clear tenant context for missing_tenant 400 errors', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 400,
        data: {
          error: 'missing_tenant',
          error_description: 'tenant required',
        },
      },
      config: {
        url: '/api/secure',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.clearTenantContext).toHaveBeenCalledTimes(1)
    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/login',
      query: {
        redirect: '/dashboard?tab=security',
        error: 'tenant required',
      },
    })
  })

  it('revalidates a concurrent authorization conflict without logout or replaying the command', async () => {
    const listener = vi.fn()
    window.addEventListener('tiny-platform:authorization-recheck', listener)
    const error = { response: { status: 409, data: { error: 'authorization_refresh_required' }, headers: {} },
      config: { url: '/sys/roles/21/navigation-grants', method: 'put' } }
    try {
      await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
      expect(listener).toHaveBeenCalledTimes(1)
      expect(mocks.routerReplace).not.toHaveBeenCalled()
      expect(mocks.logout).not.toHaveBeenCalled()
      expect(axiosState.service.put).not.toHaveBeenCalled()
    } finally { window.removeEventListener('tiny-platform:authorization-recheck', listener) }
  })

  it('should redirect to login for token_revoked 401 without silent retry', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 401,
        data: {
          error: 'token_revoked',
          error_description: 'token security state is outdated',
        },
        headers: {
          'x-trace-id': 'trace-token-revoked',
        },
      },
      config: {
        url: '/sys/users/current',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
    expect(mocks.routerReplace).toHaveBeenCalledWith({
      path: '/login',
      query: {
        redirect: '/dashboard?tab=security',
        error: 'token_revoked',
        message: 'token security state is outdated',
        traceId: 'trace-token-revoked',
      },
    })
  })

  it('keeps a tenant member removal rejection on the current page', async () => {
    const error = {
      config: { url: '/sys/tenant-memberships/3737/remove', method: 'post' },
      response: { status: 403, data: { code: 40301, detail: '成员超出授权范围' }, headers: {} },
    }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).not.toHaveBeenCalled()
  })

  it.each([
    ['/sys/users/current/active-scope', 'post', 'TARGET_SCOPE_UNAVAILABLE', false],
    ['/sys/users/current/active-scope/reauthenticate', 'post', 'TARGET_VERIFICATION_FAILED', false],
    ['/sys/users/current/active-scope', 'post', 'access_denied', true],
    ['/sys/users/current/active-scope', 'get', 'TARGET_SCOPE_UNAVAILABLE', true],
    ['/another', 'post', 'TARGET_SCOPE_UNAVAILABLE', true],
  ])('handles a target refusal only at its scope-switch endpoint: %s %s %s', async (url, method, code, redirect) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { config: { url, method, data: 'request-body' }, response: { status: 403, data: { code }, headers: {} } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirect ? 1 : 0)
    expect(mocks.logout).not.toHaveBeenCalled()
    if (url.endsWith('/reauthenticate')) expect(error.config.data).toBe('[REDACTED]')
  })

  it('should route 403 errors to exception page with trace id', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 403,
        data: {
          detail: 'forbidden',
        },
        headers: {
          'x-trace-id': 'trace-403',
        },
      },
      config: {
        url: '/api/admin',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/exception/403',
      query: {
        from: '/dashboard?tab=security',
        path: '/api/admin',
        message: 'forbidden',
        traceId: 'trace-403',
      },
    })
  })

  it.each([
    ['/platform/role-assignment-requests', 'get', true, false],
    ['/platform/role-assignment-requests', 'post', true, true],
    ['/platform/role-assignment-requests/1/approve', 'post', true, true],
    ['/platform/role-assignment-requests', 'get', false, true],
  ])('bounds local role queue denial to its opted-in read: %s %s', async (url, method, optIn, redirects) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 403, data: {}, headers: {} },
      config: { url, method, roleApprovalQueueForbiddenLocally: optIn } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/sys/roles/1040/permission-grants/20721', 'get', 503, true, false],
    ['/sys/roles/1040/permission-grants/20721', 'get', 503, false, true],
    ['/sys/roles/1040/permission-grants/20721', 'get', 403, true, true],
    ['/sys/roles/1040/permission-grants/20721', 'put', 503, true, true],
  ])('keeps only opted-in temporary grant detail reads on the page: %s %s %s', async (url, method, status, optIn, redirects) => {
    const error = { response: { status, data: {}, headers: {} },
      config: { url, method, roleGrantDetailTemporaryErrorsLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/platform/users/reference-options', 'get', true, false],
    ['/platform/users/reference-options', 'get', false, true],
    ['/platform/users/reference-options', 'post', true, true],
    ['/platform/users', 'get', true, true],
  ])('keeps only the opted-in approval form lookup local: %s %s', async (url, method, optIn, redirects) => {
    const error = { response: { status: 403, data: {}, headers: {} },
      config: { url, method, roleApprovalOptionsErrorsLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/platform/role-assignment-requests', 'post', true, false],
    ['/platform/role-assignment-requests', 'post', false, true],
    ['/platform/role-assignment-requests', 'get', true, true],
    ['/platform/role-assignment-requests/9/approve', 'post', true, true],
  ])('keeps only opted-in role submission denial on the form: %s %s', async (url, method, optIn, redirects) => {
    const error = { response: { status: 403, data: {}, headers: {} },
      config: { url, method, roleApprovalSubmitForbiddenLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/platform/role-assignment-requests/9/approve', 'post', true, false],
    ['/platform/role-assignment-requests/9/approve', 'post', false, true],
    ['/platform/role-assignment-requests/9/approve', 'get', true, true],
    ['/platform/role-assignment-requests/9/reject', 'post', true, true],
  ])('keeps only the opted-in approval denial on the page: %s %s', async (url, method, optIn, redirects) => {
    const error = { response: { status: 403, data: {}, headers: {} },
      config: { url, method, roleApprovalDecisionForbiddenLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/platform/role-assignment-requests/precheck', 'post', true, false],
    ['/platform/role-assignment-requests/precheck', 'get', true, true],
    ['/platform/role-assignment-requests/precheck', 'post', false, true],
    ['/platform/role-assignment-requests/1/approve', 'post', true, true],
  ])('bounds local proposal rejection: %s %s', async (url, method, optIn, redirects) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 403, data: {}, headers: {} },
      config: { url, method, roleApprovalPrecheckErrorsLocally: optIn } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/platform/role-assignment-requests/precheck', 'post', true, false],
    ['/platform/role-assignment-requests/precheck', 'get', true, true],
    ['/platform/role-assignment-requests/precheck', 'post', false, true],
    ['/platform/role-assignment-requests', 'post', true, true],
  ])('keeps only opted-in proposal validation local: %s %s', async (url, method, optIn, redirects) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 400, data: { detail: '目标用户已持有该角色，无需申请授予' }, headers: {} },
      config: { url, method, roleApprovalPrecheckErrorsLocally: optIn } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })

  it.each([
    ['/sys/roles/1040/navigation-grants', 'put', true, false],
    ['/sys/roles/1040/navigation-grants', 'get', true, true],
    ['/sys/roles/1040/navigation-grants', 'put', false, true],
    ['/sys/roles/1040/permissions', 'put', true, true],
    ['/sys/roles/0/navigation-grants', 'put', true, true],
  ])('handles only opted-in navigation saves locally: %s %s', async (url, method, optIn, redirects) => {
    for (const status of [400, 403]) {
      mocks.routerPush.mockClear()
      const error = { response: { status, data: {}, headers: {} }, config: { url, method, navigationGrantWriteForbiddenLocally: optIn } }
      await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
      expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
      expect(axiosState.service.put).not.toHaveBeenCalled()
    }
  })
  it.each([
    ['/sys/menus', 'post', true, false], ['/sys/ui-actions/330', 'put', true, false],
    ['/sys/api-endpoints/11', 'delete', true, false], ['/sys/menus/323/api-dependencies', 'put', true, false],
    ['/sys/ui-actions/330/requirements', 'put', true, false], ['/sys/ui-actions/330', 'get', true, true],
    ['/sys/ui-actions/330', 'put', false, true], ['/platform/users/1', 'put', true, true],
  ])('bounds resource draft rejection: %s %s', async (url, method, optIn, redirects) => {
    for (const status of [400, 403]) {
      mocks.routerPush.mockClear()
      const error = { response: { status, data: {}, headers: {} }, config: { url, method, resourceWriteErrorsLocally: optIn } }
      await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
      expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
      expect(axiosState.service.put).not.toHaveBeenCalled()
    }
  })
  it.each([[400, 'missing_tenant'], [401, 'token_revoked']])('keeps resource authentication failures global: %s %s', async (status, reason) => {
    const error = { response: { status, data: {error:reason}, headers: {} }, config: { url:'/sys/menus/323', method:'put', resourceWriteErrorsLocally:true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(status === 401 ? mocks.routerReplace : mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/login'}))
  })
  it.each(['menus','ui-actions','api-endpoints'])('surfaces %s requirements configuration rejection locally without replay',async carrier=>{
    const parser=await vi.importActual<typeof import('./problemParser')>('./problemParser')
    mocks.extractErrorFromAxios.mockImplementationOnce(parser.extractErrorFromAxios)
    const detail='接口补充访问要求与实际执行检查不一致；请保留完整前置条件'
    const error=Object.assign(new Error('Request failed with status code 400'),{
      response:{status:400,data:{type:'about:blank',title:'Bad Request',status:400,detail},headers:{}},
      config:{url:`/sys/${carrier}/22004/requirements`,method:'put',resourceWriteErrorsLocally:true},
    })
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(error.message).toBe(detail)
    expect(mocks.routerPush).not.toHaveBeenCalled();expect(mocks.routerReplace).not.toHaveBeenCalled()
    expect(axiosState.service.put).not.toHaveBeenCalled();expect(axiosState.service.post).not.toHaveBeenCalled()
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
  })
  it('still clears revoked authentication for a locally handled navigation save', async () => {
    const error = { response: { status: 401, data: { error: 'token_revoked' }, headers: {} }, config: { url: '/sys/roles/1040/navigation-grants', method: 'put', navigationGrantWriteForbiddenLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/login' }))
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
  })

  it.each([
    ['/demo/export-usage/prepare/create','post',true,true],
    ['/demo/export-usage/generate/12345678-1234-1234-1234-123456789abc/retry','post',true,true],
    ['/demo/export-usage/generate/not-a-job/retry','post',true,false],
    ['/demo/export-usage/commit/create','post',true,true],
    ['/demo/export-usage/prepare/update','post',true,true],
    ['/demo/export-usage/commit/update','post',true,true],
    ['/demo/export-usage/commit/delete','post',true,false],
    ['/demo/export-usage/prepare/generate','post',true,true],
    ['/demo/export-usage/commit/generate','post',true,true],
    ['/demo/export-usage/reserve/generate','post',true,true],
    ['/demo/export-usage/reservations/generate/12345678-1234-1234-1234-123456789abc/cancel','post',true,true],
    ['/demo/export-usage/commit/create','get',true,false],
    ['/demo/export-usage/commit/create','post',false,false],
    ['/demo/export-usage/41','post',true,false],
  ])('keeps only explicit native draft write errors local: %s %s',async(url,method,optIn,local)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    for(const status of [400,403,409]){
      mocks.routerPush.mockClear()
      const error={response:{status,data:{detail:'Field write rejected'},headers:{}},config:{url,method,nativeDemoDraftErrorsLocally:optIn}}
      await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
      expect(isNativeDemoDraftRejection(error,url)).toBe(local)
      expect(isNativeDemoDraftRejection(error,'/demo/export-usage/commit/update/other')).toBe(false)
      if(status!==409)expect(mocks.routerPush).toHaveBeenCalledTimes(local?0:1)
      expect(axiosState.service.post).not.toHaveBeenCalled()
    }
  })
  it.each([403,404,500,503])('retains pending generation reservation read errors locally without write replay: %s',async(status)=>{
    const url='/demo/export-usage/reserve/generate/12345678-1234-1234-1234-123456789abc'
    const error={response:{status,data:{detail:'Original plan unavailable'},headers:{}},config:{url,method:'get',nativeDemoResultErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error);expect(mocks.routerPush).not.toHaveBeenCalled();expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each(['/demo/export-usage/reserve/generate','/demo/export-usage/prepare/generate','/demo/export-usage/commit/generate'])('keeps unknown generation writes local without classifying500 as rollback proof: %s',async(url)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const error={response:{status:500,data:{detail:'Unknown result'},headers:{}},config:{url,method:'post',nativeDemoDraftErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error);expect(isNativeDemoDraftRejection(error,url)).toBe(false);expect(mocks.routerPush).not.toHaveBeenCalled();expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each([
    ['/demo/export-usage/reserve/generate', 'ECONNABORTED', 'timeout of 30000ms exceeded'],
    ['/demo/export-usage/commit/generate', 'ERR_NETWORK', 'Network Error'],
    ['/demo/export-usage/reservations/generate/12345678-1234-1234-1234-123456789abc/cancel', 'ECONNABORTED', 'timeout of 30000ms exceeded'],
  ])('keeps uncertain generation writes on the page for reconciliation: %s', async (url, code, message) => {
    const { isNativeDemoDraftRejection } = await import('@tiny-platform/ui-infrastructure/utils/request')
    const error = { code, message, config: { url, method: 'post', nativeDemoDraftErrorsLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(error.message).toBe('本次生成请求已保留，正在核对提交结果。')
    expect(isNativeDemoDraftRejection(error, url)).toBe(false)
    expect(mocks.routerReplace).not.toHaveBeenCalled()
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each(['/demo/export-usage', '/demo/export-usage/edit-candidates'])('keeps confirmed-create list denials local only for an explicit refresh of %s', async url => {
    const { isDeniedDemoListAfterCreate } = await import('@tiny-platform/ui-infrastructure/utils/request')
    const data = { type: 'about:blank', reason: 'NO_COMPLETE_AUTHORIZATION' }
    const error = { response: { status: 403, headers: {}, data }, config: { url, method: 'get', nativeDemoListAfterCreate: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isDeniedDemoListAfterCreate(error)).toBe(true)
    expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(mocks.routerReplace).not.toHaveBeenCalled()
    expect(isDeniedDemoListAfterCreate({ ...error, config: { ...error.config, url: '/demo/export-usage/27' } })).toBe(false)
    expect(isDeniedDemoListAfterCreate({ ...error, response: { ...error.response, data: { ...data, error: 'invalid_scope' } } })).toBe(false)
    expect(isDeniedDemoListAfterCreate({ ...error, response: { ...error.response, data: { ...data, reason: 'ACCESS_DENIED' } } })).toBe(false)
    const ordinaryRead = { ...error, config: { url, method: 'get' } }
    await expect(axiosState.responseRejected!(ordinaryRead)).rejects.toBe(ordinaryRead)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({ path: '/exception/403' }))
  })
  it.each([[400,'missing_tenant'],[403,'invalid_scope'],[401,'token_revoked'],[409,'authorization_refresh_required']])('does not turn native draft context failures into rollback proof: %s %s',async(status,reason)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const url='/demo/export-usage/commit/create'
    const error={response:{status,data:{error:reason},headers:{}},config:{url,method:'post',nativeDemoDraftErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(false)
    if(status===401)expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({path:'/login'}))
    if(status===400)expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/login'}))
    if(status===403)expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/exception/403'}))
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each(['/demo/export-usage/commit/create','/demo/export-usage/generate/12345678-1234-1234-1234-123456789abc/retry'])('keeps native draft verification challenges manual: %s',async(url)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const error=Object.assign(new Error('verification required'),{response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:demo:usage:create'},headers:{}},config:{url,method:'post',nativeDemoDraftErrorsLocally:true}})
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(true)
    expect(error.message).toContain('再次确认提交')
    expect(mocks.routerPush).not.toHaveBeenCalled();expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each(['tenant_mismatch','tenant_decommissioned','tenant_frozen','invalid_active_scope'].flatMap(reason=>[
    {reason,data:{error:reason}}, {reason,data:{code:reason}},
    {reason,data:{type:'about:blank',code:403,extensions:{errorCode:reason}}},
  ]))('keeps actual tenant context failure $reason global across Problem shapes',async({data})=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const url='/demo/export-usage/commit/create'
    const error={response:{status:403,data,headers:{}},config:{url,method:'post',nativeDemoDraftErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(false)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/exception/403'}))
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each([
    {status:400,data:{type:'about:blank',extensions:{code:'missing_tenant'}},login:true},
    {status:401,data:{type:'about:blank',extensions:{error:'token_revoked'}},login:true},
    {status:409,data:{type:'about:blank',extensions:{code:'authorization_refresh_required'}},login:false},
  ])('retains the existing global handling of extended Problem status $status',async({status,data,login})=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const url='/demo/export-usage/commit/update'
    const error={response:{status,data,headers:{}},config:{url,method:'post',nativeDemoDraftErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(false)
    if(login)expect(status===401?mocks.routerReplace:mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/login'}))
    else expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })

  it.each([
    ['create','get',true,true],['update','get',true,true],['delete','get',true,false],
    ['create','post',true,false],['create','get',false,false],
  ])('keeps only explicit result read business failures local: %s %s',async(verb,method,optIn,local)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const url=`/demo/export-usage/commands/${verb}/12345678-1234-1234-1234-123456789abc/result`
    for(const status of [400,403,409,503]){
      mocks.routerPush.mockClear()
      const error={response:{status,data:{detail:'Current object denied'},headers:{}},config:{url,method,nativeDemoResultErrorsLocally:optIn}}
      await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
      expect(isNativeDemoDraftRejection(error,url)).toBe(false)
      expect(isNativeDemoDraftRejection(error,'/demo/export-usage/commit/create')).toBe(false)
      if(status!==409)expect(mocks.routerPush).toHaveBeenCalledTimes(local?0:1)
      expect(axiosState.service.post).not.toHaveBeenCalled()
    }
    mocks.routerReplace.mockClear()
    const offline = { code: 'ERR_NETWORK', config: { url, method, nativeDemoResultErrorsLocally: optIn } }
    await expect(axiosState.responseRejected!(offline)).rejects.toBe(offline)
    expect(mocks.routerReplace).toHaveBeenCalledTimes(local ? 0 : 1)
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each([[401,'token_revoked'],[403,'tenant_frozen'],[403,'invalid_active_scope']])('keeps result context failure %s %s global without clearing pending command markers',async(status,reason)=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const key='native-demo-pending:v1:7:PLATFORM:-:create',id='12345678-1234-1234-1234-123456789abc'
    sessionStorage.setItem(key,id)
    const url=`/demo/export-usage/commands/create/${id}/result`
    const error={response:{status,data:{type:'about:blank',extensions:{error:reason}},headers:{}},config:{url,method:'get',nativeDemoResultErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(false)
    if(status===401)expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({path:'/login'}))
    else expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({path:'/exception/403'}))
    expect(sessionStorage.getItem(key)).toBe(id);expect(axiosState.service.post).not.toHaveBeenCalled()
    sessionStorage.removeItem(key)
  })
  it('never automatically replays result queries or writes after an additional verification challenge',async()=>{
    const {isNativeDemoDraftRejection}=await import('@tiny-platform/ui-infrastructure/utils/request')
    const url='/demo/export-usage/commands/create/12345678-1234-1234-1234-123456789abc/result'
    const error={response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:demo:usage:create'},headers:{}},config:{url,method:'get',nativeDemoResultErrorsLocally:true}}
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(isNativeDemoDraftRejection(error,url)).toBe(false);expect(axiosState.service.post).not.toHaveBeenCalled();expect(axiosState.service.get).not.toHaveBeenCalled()
  })

  it.each([
    ['/sys/roles/1040/permission-grants', 'put', true, false],
    ['/sys/roles/1040/permission-grants', 'get', true, true],
    ['/sys/roles/1040/permission-grants', 'put', false, true],
    ['/sys/roles/1040/permissions', 'put', true, true],
    ['/sys/roles/1040/permission-grants/20721', 'put', true, true],
    ['/sys/roles/0/permission-grants', 'put', true, true],
  ])('preserves only opted-in business grant save denials locally: %s %s', async (url, method, optIn, redirects) => {
    const error = { response: { status: 403, data: { code: 'PUBLISHED_ALLOW_COVERAGE_REQUIRED' }, headers: {} },
      config: { url, method, permissionGrantWriteForbiddenLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
    expect(axiosState.service.put).not.toHaveBeenCalled()
  })
  it('still invalidates revoked authentication on a business grant save', async () => {
    const error = { response: { status: 401, data: { error: 'token_revoked' }, headers: {} },
      config: { url: '/sys/roles/1040/permission-grants', method: 'put', permissionGrantWriteForbiddenLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/login' }))
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
  })

  it.each([
    ['/platform/workload-sources/proposals', 'post', true, 403, false],
    ['/platform/workload-sources/proposals/review-id/approve', 'post', true, 409, false],
    ['/platform/workload-sources/revoke', 'post', true, 403, false],
    ['/platform/workload-sources/workloads', 'get', true, 403, true],
    ['/platform/workload-sources/revoke', 'post', false, 403, true],
    ['/platform/policies/proposals', 'post', true, 400, false],
    ['/platform/policies/proposals/accepted-id/approve', 'post', true, 403, false],
    ['/platform/policies/proposals', 'post', true, 409, false],
    ['/platform/policies/proposals', 'post', true, 429, false],
    ['/platform/policies/proposals', 'get', true, 403, true],
    ['/platform/policies/proposals', 'post', false, 403, true],
    ['/sys/roles', 'post', true, 403, true],
  ])('bounds local policy rejection to opted-in writes: %s %s %s %s', async (url, method, optIn, status, redirects) => {
    const error = { response: { status, data: {}, headers: {} }, config: { url, method, policyPublicationWriteErrorsLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each([
    ['/sys/tenants', 'get', 403, {}, false],
    ['/sys/tenants', 'post', 403, {}, true],
    ['/sys/tenants/1', 'get', 403, {}, true],
    ['/sys/tenants', 'get', 403, { error: 'invalid_scope' }, true],
  ])('keeps optional tenant scope lookup narrow: %s %s', async (url, method, status, data, redirects) => {
    const error = { response: { status, data, headers: {} }, config: { url, method, workloadScopeLookupErrorsLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
    expect(axiosState.service.post).not.toHaveBeenCalled()
  })
  it.each([
    ['/platform/policies/proposals', 'get', {}, false],
    ['/platform/policies/proposals/id', 'get', {}, true],
    ['/platform/policies/proposals', 'post', {}, true],
    ['/platform/policies/proposals', 'get', { error: 'invalid_scope' }, true],
  ])('keeps lazy policy content refusal local only on the explicit list read: %s %s', async (url, method, data, redirects) => {
    const error = { response: { status: 403, data, headers: {} }, config: { url, method, policyPublicationReadErrorsLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledTimes(redirects ? 1 : 0)
  })
  it('still invalidates revoked authentication on policy publication writes' , async () => {
    const error = { response: { status: 401, data: { error: 'token_revoked' }, headers: {} },
      config: { url: '/platform/policies/proposals', method: 'post', policyPublicationWriteErrorsLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/login' }))
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
  })

  it('keeps optional projection denial local without converting it into success', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = {
      response: { status: 403, data: { detail: 'Current UI projection source required' }, headers: {} },
      config: { url: '/sys/navigation/ui-actions', method: 'get', uiProjectionForbiddenLocally: true },
    }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(mocks.routerReplace).not.toHaveBeenCalled()
  })

  it.each([
    ['/sys/roles', 'get', true],
    ['/sys/navigation/ui-actions', 'post', true],
    ['/sys/navigation/ui-actions', 'get', false],
  ])('does not suppress normal forbidden routing for %s %s (opt-in %s)', async (url, method, optIn) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = {
      response: { status: 403, data: { detail: 'forbidden' }, headers: {} },
      config: { url, method, uiProjectionForbiddenLocally: optIn },
    }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({ path: '/exception/403' }))
  })

  it('still requires login for revoked authentication on an optional projection', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = {
      response: { status: 401, data: { error: 'token_revoked' }, headers: {} },
      config: { url: '/sys/navigation/ui-actions', method: 'get', uiProjectionForbiddenLocally: true },
    }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/login' }))
  })

  it.each([
    ['/metrics/idempotent', 403], ['/metrics/idempotent', 500], ['/metrics/idempotent/top-keys', 503],
    ['/metrics/idempotent/top-keys', 'ECONNABORTED'], ['/metrics/idempotent', 'ERR_NETWORK'],
  ] as const)('delivers a workbench metrics failure to its card: %s %s', async (url, failure) => {
    const config = { url, method: 'get', dashboardMetricsErrorsLocally: true }
    const error = typeof failure === 'number'
      ? { config, response: { status: failure, headers: {}, data: {} } }
      : { config, code: failure }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(mocks.routerReplace).not.toHaveBeenCalled()
  })

  it.each([
    ['/metrics/idempotent', 'get', false],
    ['/metrics/idempotent/mq', 'get', true],
    ['/metrics/idempotent', 'post', true],
  ])('keeps global recovery for %s %s with dashboard opt-in %s', async (url, method, optIn) => {
    const error = { config: { url, method, dashboardMetricsErrorsLocally: optIn }, code: 'ERR_NETWORK' }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/exception/503' }))
  })

  it.each([[401, 'token_revoked'], [400, 'missing_tenant']])('retains session recovery for dashboard metrics: %s', async (status, code) => {
    const error = { config: { url: '/metrics/idempotent', method: 'get', dashboardMetricsErrorsLocally: true },
      response: { status, headers: {}, data: { error: code } } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect([...mocks.routerPush.mock.calls, ...mocks.routerReplace.mock.calls])
      .toContainEqual([expect.objectContaining({ path: '/login' })])
  })

  it.each([502, 503, 504])('keeps optional projection %s local and rejects the read', async status => {
    const error = { response: { status, data: {}, headers: {} }, config: { url: '/sys/navigation/ui-actions', method: 'get', uiProjectionForbiddenLocally: true } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(mocks.routerReplace).not.toHaveBeenCalled()
  })

  it.each([
    ['/sys/navigation/ui-actions', 'get', true, false],
    ['/sys/navigation/ui-actions', 'get', false, true],
    ['/sys/navigation/ui-actions', 'put', true, true],
    ['/sys/roles/1040/navigation-grants', 'get', true, true],
  ])('limits local projection network handling to exact opted-in reads (%s %s %s)', async (url, method, optIn, redirects) => {
    const error = { code: 'ECONNABORTED', message: 'timeout', config: { url, method, uiProjectionForbiddenLocally: optIn } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).toHaveBeenCalledTimes(redirects ? 1 : 0)
    expect(axiosState.service.put).not.toHaveBeenCalled()
  })

  it.each(['/sys/numbering/governance/quota', '/sys/numbering/governance/template-diff'])('keeps optional numbering GET denial local: %s', async (url) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 403, data: {}, headers: {} }, config: { url, method: 'get', numberingGovernanceForbiddenLocally: true } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).not.toHaveBeenCalled()
  })

  it.each([
    ['/sys/numbering/rules', 'get', true],
    ['/sys/numbering/governance/quota', 'post', true],
    ['/sys/numbering/governance/template-diff', 'get', false],
  ])('preserves other numbering denials: %s %s %s', async (url, method, optIn) => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 403, data: {}, headers: {} }, config: { url, method, numberingGovernanceForbiddenLocally: optIn } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({ path: '/exception/403' }))
  })

  it('does not suppress revoked authentication on optional numbering reads', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const error = { response: { status: 401, data: { error: 'token_revoked' }, headers: {} }, config: { url: '/sys/numbering/governance/quota', method: 'get', numberingGovernanceForbiddenLocally: true } }
    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.refreshAccessTokenOnce).not.toHaveBeenCalled()
    expect(mocks.routerReplace).toHaveBeenCalledWith(expect.objectContaining({ path: '/login' }))
  })

  it('should not mislabel session correlation id as an HTTP trace id', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 404,
        data: {
          detail: 'not found',
        },
        headers: {},
      },
      config: {
        url: '/api/missing',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/exception/404',
      query: {
        from: '/dashboard?tab=security',
        path: '/api/missing',
        message: 'not found',
        traceId: undefined,
      },
    })
  })

  it('should route 500 errors to exception page with response trace id', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 500,
        data: {
          message: 'server exploded',
        },
        headers: {
          'x-trace-id': 'trace-500',
        },
      },
      config: {
        url: '/api/system',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/exception/500',
      query: {
        from: '/dashboard?tab=security',
        path: '/api/system',
        message: 'server exploded',
        traceId: 'trace-500',
      },
    })
  })

  it('shows the server problem and trace for a failed synchronous file request', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as ResponseRejected
    const problem = { detail: '导出授权凭证超出系统容量', traceId: 'export-trace' }
    const error = {
      response: {
        status: 500,
        data: new Blob([JSON.stringify(problem)], { type: 'application/problem+json' }),
        headers: {},
      },
      config: { url: '/export/sync' },
    }

    await expect(rejected(error)).rejects.toBe(error)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({
      path: '/exception/500',
      query: expect.objectContaining({ message: problem.detail, traceId: problem.traceId }),
    }))
  })

  it('keeps native download availability errors in the receipt and still enforces access denial', async () => {
    const rejected = axiosState.responseRejected!
    const config = {
      method: 'get', url: '/export/task/00000000-0000-4000-8000-000000000007/download',
      nativeExportDownloadErrorsLocally: true,
    }
    const unavailable = { config, response: { status: 500, data: {}, headers: {} } }
    await expect(rejected(unavailable)).rejects.toBe(unavailable)
    expect(mocks.routerPush).not.toHaveBeenCalled()

    const denied = { config, response: { status: 403, data: {}, headers: {} } }
    await expect(rejected(denied)).rejects.toBe(denied)
    expect(mocks.routerPush).toHaveBeenCalledWith(expect.objectContaining({ path: '/exception/403' }))
  })

  it('should route 503 errors to service unavailable exception page', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error = {
      response: {
        status: 503,
        data: {
          error: 'workflow_engine_disabled',
          message: '当前运行环境未启用流程引擎，流程管理接口不可用',
        },
        headers: {
          'x-trace-id': 'trace-503',
        },
      },
      config: {
        url: '/process/definitions',
      },
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.routerPush).toHaveBeenCalledWith({
      path: '/exception/503',
      query: {
        from: '/dashboard?tab=security',
        path: '/process/definitions',
        message: '当前运行环境未启用流程引擎，流程管理接口不可用',
        traceId: 'trace-503',
      },
    })
  })

  it('should enrich 409 conflicts without redirecting', async () => {
    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const error: any = {
      response: {
        status: 409,
        data: {
          title: 'conflict',
        },
        headers: {},
      },
      config: {
        url: '/api/resource',
      },
      message: 'original',
    }

    await expect(rejected!(error)).rejects.toBe(error)

    expect(mocks.extractErrorInfo).toHaveBeenCalledWith(error)
    expect(mocks.extractErrorFromAxios).toHaveBeenCalledWith(error, '操作失败')
    expect(error.message).toBe('conflict')
    expect(error.errorInfo).toEqual({ code: 40903, message: 'conflict', status: 409 })
    expect(mocks.routerPush).not.toHaveBeenCalled()
    expect(mocks.routerReplace).not.toHaveBeenCalled()
  })

  it.each([
    ['get', 'ECONNABORTED', true, undefined],
    ['get', 'ETIMEDOUT', true, undefined],
    ['get', 'ERR_NETWORK', true, 'connection'],
    ['get', 'ECONNABORTED', false, 'timeout'],
    ['put', 'ECONNABORTED', true, 'timeout'],
    ['get', 'ERR_CANCELED', false, undefined],
  ] as const)('routes %s %s with local read timeout %s', async (method, code, readTimeoutLocally, reason) => {
    const error = { code, config: { method, url: '/sys/roles', readTimeoutLocally } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    if (reason) {
      expect(mocks.routerReplace).toHaveBeenCalledWith({
        path: '/exception/503', query: { redirect: mocks.currentRouteValue.fullPath, reason },
      })
    } else {
      expect(mocks.routerReplace).not.toHaveBeenCalled()
    }
    expect(mocks.routerPush).not.toHaveBeenCalled()
  })

  it('keeps an aborted XHR distinct from a client timeout', async () => {
    const error = { code: 'ECONNABORTED', message: 'Request aborted', config: { method: 'get' } }
    await expect(axiosState.responseRejected!(error)).rejects.toBe(error)
    expect(mocks.routerReplace).not.toHaveBeenCalled()
  })

  it('should preserve target on network failure and stay on the recovery page', async () => {
    vi.useFakeTimers()

    const rejected = axiosState.service.interceptors.response.use.mock.calls[0]?.[1] as
      | ResponseRejected
      | undefined
    expect(rejected).toBeTypeOf('function')

    const firstError = {
      code: 'ERR_NETWORK',
      message: 'Network Error',
      config: {
        url: '/api/first',
      },
    }
    const secondError = {
      code: 'ERR_NETWORK',
      message: 'Network Error',
      config: {
        url: '/api/second',
      },
    }

    await expect(rejected!(firstError)).rejects.toBe(firstError)
    mocks.currentRouteValue.path = '/exception/503'
    await expect(rejected!(secondError)).rejects.toBe(secondError)

    vi.advanceTimersByTime(200)

    expect(mocks.routerReplace).toHaveBeenCalledTimes(1)
    expect(mocks.routerReplace).toHaveBeenCalledWith({ path: '/exception/503', query: { redirect: '/dashboard?tab=security', reason: 'connection' } })
  })
})
