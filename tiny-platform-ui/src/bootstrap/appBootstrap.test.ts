import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  login: vi.fn(),
  restoreAuthState: vi.fn(),
  checkSecurityState: vi.fn(),
  loadAndRegisterPermission: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    login: mocks.login,
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/authBootstrap', () => ({
  restoreAuthState: mocks.restoreAuthState,
}))

vi.mock('@/security/securityBootstrap', () => ({
  checkSecurityState: mocks.checkSecurityState,
}))

vi.mock('@/permission/permissionBootstrap', () => ({
  loadAndRegisterPermission: mocks.loadAndRegisterPermission,
}))

describe('runAppBootstrap', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('reports the actual pending check throughout a successful bootstrap', async () => {
    const { runAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    const boot = useBootState()
    const stages: string[] = []
    const record = (status: string) => {
      stages.push(boot.message)
      return Promise.resolve({ status })
    }
    mocks.restoreAuthState.mockImplementation(() => record('authenticated'))
    mocks.checkSecurityState.mockImplementation(() => record('passed'))
    mocks.loadAndRegisterPermission.mockImplementation(() => record('ready'))
    const router = { replace: vi.fn(), currentRoute: { value: { fullPath: '/bootstrap' } } }
    expect((await runAppBootstrap(router as any, '/')).status).toBe('ready')
    expect(stages).toEqual(['正在核验身份', '正在检查安全设置', '正在加载菜单'])
    expect(router.replace).toHaveBeenCalledWith('/')
  })

  it.each([
    ['totp_bind_required', '/self/security/totp-bind', '请设置两步验证'],
    ['totp_bind_recommended', '/self/security/totp-bind', '请选择是否设置两步验证'],
    ['totp_verify_required', '/self/security/totp-verify', '请完成两步验证'],
  ])('hands off %s with an actionable prompt before navigation completes', async (status, path, message) => {
    const { runAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    mocks.restoreAuthState.mockResolvedValue({ status: 'authenticated' })
    mocks.checkSecurityState.mockResolvedValue({ status })
    const replace = vi.fn(() => {
      expect(useBootState()).toMatchObject({ status: 'redirecting', message, ready: false })
    })
    const router = { replace, currentRoute: { value: { fullPath: '/bootstrap' } } }
    expect((await runAppBootstrap(router as any, '/system/role')).status).toBe('redirecting')
    expect(replace).toHaveBeenCalledWith({ path, query: { redirect: '/system/role' }, replace: true })
    expect(mocks.loadAndRegisterPermission).not.toHaveBeenCalled()
  })

  it('keeps the destination gated and offers a menu retry when verification times out', async () => {
    mocks.restoreAuthState.mockResolvedValue({ status: 'authenticated' })
    mocks.checkSecurityState.mockResolvedValue({ status: 'passed' })
    mocks.loadAndRegisterPermission.mockResolvedValue({ status: 'menu_timeout', message: '菜单加载超时' })
    const { runAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    const router = { replace: vi.fn(), currentRoute: { value: { fullPath: '/bootstrap' } } }
    await runAppBootstrap(router as any, '/system/role')
    expect(useBootState().ready).toBe(false)
    expect(useBootState().error).toMatchObject({ code: 'menu_timeout', message: '菜单加载超时', detail: expect.stringContaining('重新尝试') })
    expect(router.replace).not.toHaveBeenCalled()
    expect(mocks.login).not.toHaveBeenCalled()
  })
  it('presents menu denial as authorization to check without claiming an unassigned permission', async () => {
    mocks.restoreAuthState.mockResolvedValue({ status: 'authenticated' })
    mocks.checkSecurityState.mockResolvedValue({ status: 'passed' })
    mocks.loadAndRegisterPermission.mockResolvedValue({ status: 'menu_forbidden', message: '当前账号无法读取菜单' })
    const { runAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    const router = { replace: vi.fn(), currentRoute: { value: { fullPath: '/bootstrap' } } }
    expect((await runAppBootstrap(router as any, '/dashboard')).status).toBe('permission_error')
    const boot = useBootState()
    expect(boot.ready).toBe(false); expect(boot.error?.code).toBe('menu_forbidden')
    expect(boot.error?.message).toBe('当前账号无法读取菜单')
    expect(boot.error?.detail).toContain('联系管理员核对')
    expect(boot.error?.detail).not.toContain('未分配')
    expect(router.replace).not.toHaveBeenCalled()
  })
  it('rechecks menu authorization after a completed denial instead of retaining the old bootstrap result', async () => {
    mocks.restoreAuthState.mockResolvedValue({ status: 'authenticated' })
    mocks.checkSecurityState.mockResolvedValue({ status: 'passed' })
    mocks.loadAndRegisterPermission.mockResolvedValue({ status: 'menu_forbidden', message: '当前账号无法读取菜单' })
    const { runAppBootstrap, cancelAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    const router = { replace: vi.fn(), currentRoute: { value: { fullPath: '/bootstrap' } } }
    await runAppBootstrap(router as any, '/dashboard')
    const firstRun = useBootState().runId
    cancelAppBootstrap()
    expect(useBootState().error).toBeNull()
    await runAppBootstrap(router as any, '/dashboard')
    expect(mocks.loadAndRegisterPermission).toHaveBeenCalledTimes(2)
    expect(useBootState().runId).toBeGreaterThan(firstRun)
    expect(useBootState().status).toBe('error'); expect(useBootState().error?.code).toBe('menu_forbidden')
  })

  it('shares an in-flight retry on the bootstrap page and returns to its original target', async () => {
    let complete!: (result: { status: string }) => void
    mocks.restoreAuthState.mockResolvedValue({ status: 'authenticated' })
    mocks.checkSecurityState.mockResolvedValue({ status: 'passed' })
    mocks.loadAndRegisterPermission.mockImplementation(() => new Promise(done => { complete = done }))
    const { runAppBootstrap } = await import('./appBootstrap')
    const router = { replace: vi.fn(), currentRoute: { value: { fullPath: '/bootstrap' } } }
    const first = runAppBootstrap(router as any, '/system/resource/menus')
    const concurrent = runAppBootstrap(router as any, '/system/resource/menus')
    expect(concurrent).toBe(first)
    await vi.waitFor(() => expect(mocks.loadAndRegisterPermission).toHaveBeenCalledTimes(1))
    complete({ status: 'ready' })
    expect((await concurrent).status).toBe('ready')
    expect(router.replace).toHaveBeenCalledWith('/system/resource/menus')
  })

  it('returns backend-only /login redirects to the auth server instead of Vue /login', async () => {
    const assignSpy = vi.fn()
    vi.stubGlobal('location', {
      ...window.location,
      assign: assignSpy,
      href: window.location.href,
      pathname: window.location.pathname,
      search: window.location.search,
      origin: window.location.origin,
    })

    const { runAppBootstrap } = await import('./appBootstrap')
    const router = {
      replace: vi.fn(),
      currentRoute: {
        value: {
          fullPath: '/bootstrap?redirect=/login',
        },
      },
    }

    const result = await runAppBootstrap(router as any, '/login')

    expect(result.status).toBe('redirecting')
    expect(assignSpy).toHaveBeenCalledWith(`${import.meta.env.VITE_API_BASE_URL}/login`)
    expect(router.replace).not.toHaveBeenCalled()
    expect(mocks.restoreAuthState).not.toHaveBeenCalled()
    expect(mocks.checkSecurityState).not.toHaveBeenCalled()
    expect(mocks.loadAndRegisterPermission).not.toHaveBeenCalled()
    expect(mocks.login).not.toHaveBeenCalled()
  })

  it('shows bootstrap auth service unavailable when tenant authorize redirect cannot reach oidc metadata', async () => {
    mocks.restoreAuthState.mockResolvedValue({
      status: 'tenant_authorize_required',
      message: '需要跳转认证中心完成登录',
    })
    mocks.login.mockRejectedValue(new TypeError('Failed to fetch'))

    const { runAppBootstrap } = await import('./appBootstrap')
    const { useBootState } = await import('./bootState')
    const router = {
      replace: vi.fn(),
      currentRoute: {
        value: {
          fullPath: '/bootstrap?redirect=/',
        },
      },
    }

    const result = await runAppBootstrap(router as any, '/')
    const boot = useBootState()

    expect(result.status).toBe('auth_error')
    expect(result.message).toBe('认证服务暂不可用')
    expect(boot.status).toBe('error')
    expect(boot.error?.code).toBe('auth_service_unavailable')
    expect(boot.error?.message).toBe('认证服务暂不可用')
    expect(boot.error?.detail).toContain('请确认后端认证服务已启动后重试')
    expect(router.replace).not.toHaveBeenCalled()
    expect(mocks.checkSecurityState).not.toHaveBeenCalled()
    expect(mocks.loadAndRegisterPermission).not.toHaveBeenCalled()
  })
})
