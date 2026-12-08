import { beforeEach, describe, expect, it, vi } from 'vitest'

type RedirectFn = (route: unknown) => unknown

const routerMocks = vi.hoisted(() => ({
  isAuthenticated: false,
  tenantCode: 'default' as string | null,
  loginMode: 'TENANT' as 'TENANT' | 'PLATFORM',
  activeTenantId: null as string | null,
  login: vi.fn<(...args: unknown[]) => Promise<void>>(),
  menuTree: vi.fn<() => Promise<unknown[]>>(),
  logger: {
    log: vi.fn(),
    debug: vi.fn(),
    info: vi.fn(),
    warn: vi.fn(),
    error: vi.fn(),
  },
  message: {
    destroy: vi.fn(),
    warning: vi.fn(),
    error: vi.fn(),
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: { value: { username: 'test-user', authorities: [] } },
    isAuthenticated: {
      get value() {
        return routerMocks.isAuthenticated
      },
    },
    login: routerMocks.login,
    logout: vi.fn(),
    getAccessToken: vi.fn(),
    fetchWithAuth: vi.fn(),
  }),
  initPromise: Promise.resolve(),
}))

vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({
  menuTree: routerMocks.menuTree,
}))

vi.mock('@/permission/menuTreeLoader', () => ({
  loadVerifiedMenuTree: async () => ({
    menus: await routerMocks.menuTree(),
    source: 'network',
  }),
}))

vi.mock('ant-design-vue', () => ({
  message: routerMocks.message,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => ({
  default: routerMocks.logger,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/correlationId', () => ({
  getCurrentCorrelationId: () => 'trace-test',
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  getTenantCode: () => routerMocks.tenantCode,
  getLoginMode: () => routerMocks.loginMode,
  getActiveTenantId: () => routerMocks.activeTenantId,
}))

async function loadRouterModule() {
  vi.resetModules()
  return import('./index')
}

async function markRuntimeReady() {
  const boot = await import('@/bootstrap/bootState')
  const menuState = await import('./menuState')
  boot.beginBootRun('/')
  boot.markBootReady()
  menuState.updateMenuRouteState({
    loading: false,
    loaded: true,
    error: null,
    menus: [],
    lastLoadedAt: Date.now(),
  })
}

describe('router guards', () => {
  it('requires the server baseline projection even for the statically registered workbench', async () => {
    const { default: router, dynamicRoutesGuard } = await loadRouterModule()
    const { markBootReady } = await import('@/bootstrap/bootState')
    const { updateMenuRouteState } = await import('./menuState')
    markBootReady(); routerMocks.isAuthenticated = true
    const home = router.resolve('/')
    updateMenuRouteState({ loaded: true, menus: [] })
    expect(await dynamicRoutesGuard(home as any, home as any, vi.fn())).toMatchObject({ path: '/exception/403' })
    updateMenuRouteState({ loaded: true, menus: [{ id: 307, url: '/', title: '工作台', enabled: true } as any] })
    expect(await dynamicRoutesGuard(home as any, home as any, vi.fn())).toBe(true)
  })
  it('requires explicit visible menus for profile pages while retaining authentication', async () => {
    const { default: router, dynamicRoutesGuard, authGuard } = await loadRouterModule()
    const { markBootReady } = await import('@/bootstrap/bootState')
    const { updateMenuRouteState } = await import('./menuState')
    markBootReady(); updateMenuRouteState({ loaded: true, menus: [] })
    routerMocks.isAuthenticated = true
    for (const path of ['/profile/center', '/profile/setting']) {
      const route = router.resolve(path)
      expect(route.name).not.toBe('NotFound')
      expect(route.meta.requiresAuth).toBe(true)
      expect(await dynamicRoutesGuard(route as any, router.resolve('/platform/users/governance') as any, vi.fn())).toMatchObject({ path: '/exception/403' })
      routerMocks.isAuthenticated = false
      expect(await authGuard(route as any, route as any, vi.fn())).toMatchObject({ path: '/login' })
      routerMocks.isAuthenticated = true
    }
    const business = router.resolve('/platform/users/governance')
    expect(await dynamicRoutesGuard(business as any, business as any, vi.fn())).toMatchObject({ path: '/exception/403' })
  })

  beforeEach(() => {
    routerMocks.isAuthenticated = false
    routerMocks.tenantCode = 'default'
    routerMocks.loginMode = 'TENANT'
    routerMocks.activeTenantId = null
    routerMocks.login.mockReset().mockResolvedValue(undefined)
    routerMocks.menuTree.mockReset().mockResolvedValue([])
    routerMocks.logger.log.mockReset()
    routerMocks.logger.debug.mockReset()
    routerMocks.logger.info.mockReset()
    routerMocks.logger.warn.mockReset()
    routerMocks.logger.error.mockReset()
    routerMocks.message.destroy.mockReset()
    routerMocks.message.warning.mockReset()
    routerMocks.message.error.mockReset()
    window.history.replaceState({}, '', '/')
  })

  it('keeps a real catch-all route instead of redirecting immediately to /exception/404', async () => {
    const { default: router } = await loadRouterModule()

    const notFoundRoute = router.getRoutes().find((route) => route.name === 'NotFound')

    expect(notFoundRoute).toBeTruthy()
    expect(notFoundRoute?.redirect).toBeUndefined()
    expect(notFoundRoute?.components?.default).toBeTypeOf('function')
  })

  it('redirects protected business routes to bootstrap before heavy auth work', async () => {
    const { authGuard } = await loadRouterModule()

    const result = await authGuard(
      {
        path: '/system/menu',
        fullPath: '/system/menu',
        meta: {},
        query: {},
      } as any,
      {} as any,
      undefined as any,
    )

    expect(routerMocks.login).not.toHaveBeenCalled()
    expect(result).toEqual({
      path: '/bootstrap',
      query: {
        redirect: '/system/menu',
      },
      replace: true,
    })
  })

  it('allows bootstrap and security routes without bootstrap recursion', async () => {
    const { authGuard } = await loadRouterModule()

    for (const path of ['/bootstrap', '/self/security/totp-bind']) {
      const result = await authGuard(
        {
          path,
          fullPath: path,
          meta: {},
          query: {},
        } as any,
        {} as any,
        undefined as any,
      )
      expect(result).toBe(true)
    }

    expect(routerMocks.login).not.toHaveBeenCalled()
  })

  it('does not register OIDC callback routes', async () => {
    const { default: router } = await loadRouterModule()

    expect(router.getRoutes().some((route) => route.path === '/oidc/silent-callback')).toBe(false)
    expect(router.getRoutes().some((route) => route.path === '/callback')).toBe(false)
  })

  it('redirects platform runtime module entry to platform console in platform mode', async () => {
    const { platformRuntimeBridgeGuard } = await loadRouterModule()
    await markRuntimeReady()

    routerMocks.isAuthenticated = true
    routerMocks.loginMode = 'PLATFORM'
    routerMocks.activeTenantId = '31'

    const result = await platformRuntimeBridgeGuard(
      {
        path: '/scheduling/chain',
        fullPath: '/scheduling/chain?view=all',
        meta: {},
        query: {
          view: 'all',
        },
      } as any,
      {} as any,
      undefined as any,
    )

    expect(result).toMatchObject({
      path: '/platform/scheduling/chain',
      replace: true,
      query: {
        view: 'all',
      },
    })
    const alias = { path: '/scheduling-ops/business-roles', meta: { menuInfo: { contentPage: { id: 305, url: '/system/role' } } } }
    expect(await platformRuntimeBridgeGuard(alias as any, {} as any, vi.fn())).toBe(true)
  })

  it('rejects reference addresses claimed by system, backend or registered dynamic-segment routes', async () => {
    const { default: router } = await loadRouterModule()
    const { referenceRouteError } = await import('@tiny-platform/ui-infrastructure/utils/navigation')
    for (const path of ['/platform/tenants/123', '/platform/my-tab', '/sys/example', '/exception/example', '/assets/styles']) {
      expect(referenceRouteError(path, router)).toBeTruthy()
    }
    expect(referenceRouteError('/system/team-roles', router)).toBeUndefined()
  })

  it('groups platform process routes into one workspace tab and lets the page choose its projected default', async () => {
    const { default: router } = await loadRouterModule()

    const routes = [
      ['/platform/process', 'PlatformProcessModule'],
      ['/platform/process/modeling', 'PlatformProcessModeling'],
      ['/platform/process/definition', 'PlatformProcessDefinition'],
      ['/platform/process/instance', 'PlatformProcessInstance'],
      ['/platform/process/task', 'PlatformProcessTask'],
      ['/platform/process/deployment', 'PlatformProcessDeployment'],
    ] as const
    for (const [path, name] of routes) {
      const resolved = router.resolve(path)
      expect(resolved.name).toBe(name)
      expect(resolved.matched.at(-1)?.redirect).toBeUndefined()
      expect(resolved.meta).toMatchObject({
        navigationTabGroup: 'platform-process',
        navigationTabTitle: '平台流程管理',
      })
    }
  })

  it('resolves platform dict tab child routes and redirects base path to the default child route', async () => {
    const { default: router } = await loadRouterModule()

    const childRoute = router.resolve('/platform/dicts/overrides')
    expect(childRoute.name).toBe('PlatformDictOverrides')

    const baseRoute = router.resolve('/platform/dicts?activeTenantId=9')
    const redirect = baseRoute.matched[baseRoute.matched.length - 1]?.redirect
    expect(typeof redirect).toBe('function')
    expect((redirect as RedirectFn)(baseRoute)).toEqual({
      path: '/platform/dicts/type',
      query: {},
    })
  })

  it('groups platform scheduling tabs and detail routes into one workspace without a fixed default', async () => {
    const { default: router } = await loadRouterModule()

    const baseRoute = router.resolve('/platform/scheduling?activeTenantId=9')
    const baseRecord = baseRoute.matched.at(-1)!
    expect(baseRecord.redirect).toBeUndefined()
    expect(baseRecord.components?.default).toBeDefined()

    const tabs = [
      ['chain', 'PlatformSchedulingChain'],
      ['task', 'PlatformSchedulingTask'],
      ['task-type', 'PlatformSchedulingTaskType'],
      ['logs', 'PlatformSchedulingLogs'],
      ['history', 'PlatformSchedulingHistory'],
      ['audit', 'PlatformSchedulingAudit'],
      ['cluster', 'PlatformSchedulingCluster'],
    ] as const
    const workspace = {
      navigationTabGroup: 'platform-scheduling',
      navigationTabTitle: '平台调度管理',
      reusePageShell: true,
    }
    expect(baseRoute.meta).toMatchObject(workspace)
    for (const [path, name] of tabs) {
      const resolved = router.resolve(`/platform/scheduling/${path}`)
      expect(resolved.name).toBe(name)
      expect(resolved.meta).toMatchObject(workspace)
      expect(resolved.matched.at(-1)?.components?.default).toBe(baseRecord.components?.default)
    }
    for (const [path, name] of [
      ['chain/detail', 'PlatformChainDetail'],
      ['chain/history', 'PlatformChainHistory'],
    ] as const) {
      const resolved = router.resolve(`/platform/scheduling/${path}`)
      expect(resolved.name).toBe(name)
      expect(resolved.meta).toMatchObject(workspace)
      expect(resolved.matched.at(-1)?.components?.default).toBeDefined()
    }
  })

  it('resolves platform user child routes without hardcoding an ungranted default child', async () => {
    const { default: router } = await loadRouterModule()

    const childRoute = router.resolve('/platform/users/tenant-stewardship')
    expect(childRoute.name).toBe('PlatformTenantStewardship')

    const baseRoute = router.resolve('/platform/users?tenantId=9')
    expect(baseRoute.matched.at(-1)?.redirect).toBeUndefined()
    expect(baseRoute.matched.at(-1)?.components?.default).toBeDefined()
  })

  it('resolves platform audit child routes and redirects base path to the default child route', async () => {
    const { default: router } = await loadRouterModule()

    const childRoute = router.resolve('/platform/audit/authorization')
    expect(childRoute.name).toBe('PlatformAuthorizationAudit')

    const baseRoute = router.resolve('/platform/audit?activeTenantId=9')
    const redirect = baseRoute.matched[baseRoute.matched.length - 1]?.redirect
    expect(typeof redirect).toBe('function')
    expect((redirect as RedirectFn)(baseRoute)).toEqual({
      path: '/platform/audit/authentication',
      query: {},
    })
  })

  it('resolves platform role constraint child routes and redirects base path to the default child route', async () => {
    const { default: router } = await loadRouterModule()

    const childRoute = router.resolve('/platform/role-constraints/violations')
    expect(childRoute.name).toBe('PlatformRoleConstraintViolations')

    const baseRoute = router.resolve('/platform/role-constraints?activeTenantId=9')
    const redirect = baseRoute.matched[baseRoute.matched.length - 1]?.redirect
    expect(typeof redirect).toBe('function')
    expect((redirect as RedirectFn)(baseRoute)).toEqual({
      path: '/platform/role-constraints/hierarchy',
      query: {},
    })
  })

  it('loads dynamic menu routes through permission bootstrap instead of router guard', async () => {
    const module = await loadRouterModule()
    const router = module.default
    const { loadAndRegisterPermission } = await import('@/permission/permissionBootstrap')

    routerMocks.isAuthenticated = true
    routerMocks.menuTree.mockResolvedValue([
      {
        id: 200,
        title: '菜单管理',
        url: '/system/menu',
        component: '/views/menu/Menu.vue',
        enabled: true,
        hidden: false,
        children: [],
      },
    ])

    const unresolvedTarget = router.resolve('/system/menu') as any
    expect(unresolvedTarget.name).toBe('NotFound')

    const result = await loadAndRegisterPermission(router)

    expect(routerMocks.menuTree).toHaveBeenCalledTimes(1)
    expect(result.status).toBe('ready')

    const resolvedAfterLoad = router.resolve('/system/menu')
    expect(resolvedAfterLoad.name).not.toBe('NotFound')
    expect(resolvedAfterLoad.meta.title).toBe('菜单管理')
  })

  it('keeps permission bootstrap fail-closed when menu tree is empty', async () => {
    const module = await loadRouterModule()
    const { loadAndRegisterPermission } = await import('@/permission/permissionBootstrap')
    const menuState = await import('./menuState')

    routerMocks.menuTree.mockResolvedValue([])

    const result = await loadAndRegisterPermission(module.default)

    expect(result.status).toBe('empty_menu')
    expect(menuState.useMenuRouteState().loaded).toBe(false)
    expect(menuState.useMenuRouteState().error).toContain('没有可用的业务菜单')
  })

  it('keeps permission bootstrap fail-closed when menu URL is external', async () => {
    const module = await loadRouterModule()
    const { loadAndRegisterPermission } = await import('@/permission/permissionBootstrap')
    const menuState = await import('./menuState')

    routerMocks.menuTree.mockResolvedValue([
      {
        id: 201,
        name: 'external-menu',
        title: '外部菜单',
        url: 'https://evil.example/system/menu',
        component: '/views/menu/Menu.vue',
        enabled: true,
        hidden: false,
        children: [],
      },
    ])

    const result = await loadAndRegisterPermission(module.default)

    expect(result.status).toBe('route_register_error')
    expect(result.diagnostics?.invalidUrls).toEqual([
      {
        menu: 'external-menu',
        url: 'https://evil.example/system/menu',
      },
    ])
    expect(menuState.useMenuRouteState().loaded).toBe(false)
    expect(menuState.useMenuRouteState().error).toContain('菜单路由配置存在无效路径')
  })

  it('keeps permission bootstrap fail-closed when menu component is missing', async () => {
    const module = await loadRouterModule()
    const router = module.default
    const { loadAndRegisterPermission } = await import('@/permission/permissionBootstrap')
    const menuState = await import('./menuState')

    routerMocks.menuTree.mockResolvedValue([
      {
        id: 202,
        name: 'missing-component',
        title: '缺失组件',
        url: '/broken/component',
        component: '/views/missing/Nope.vue',
        enabled: true,
        hidden: false,
        children: [],
      },
    ])

    const result = await loadAndRegisterPermission(router)

    expect(result.status).toBe('route_register_error')
    expect(result.diagnostics?.missingComponents).toEqual([
      {
        menu: 'missing-component',
        component: '/views/missing/Nope.vue',
      },
    ])
    expect(router.resolve('/broken/component').name).toBe('NotFound')
    expect(menuState.useMenuRouteState().loaded).toBe(false)
    expect(menuState.useMenuRouteState().error).toContain('菜单路由配置存在无效路径')
  })

  it('keeps permission bootstrap fail-closed when menu paths are duplicated', async () => {
    const module = await loadRouterModule()
    const router = module.default
    const { loadAndRegisterPermission } = await import('@/permission/permissionBootstrap')
    const menuState = await import('./menuState')

    routerMocks.menuTree.mockResolvedValue([
      {
        id: 203,
        name: 'system-menu-a',
        title: '菜单管理 A',
        url: '/system/menu',
        component: '/views/menu/Menu.vue',
        enabled: true,
        hidden: false,
        children: [],
      },
      {
        id: 204,
        name: 'system-menu-b',
        title: '菜单管理 B',
        url: '/system/menu',
        component: '/views/menu/Menu.vue',
        enabled: true,
        hidden: false,
        children: [],
      },
    ])

    const result = await loadAndRegisterPermission(router)

    expect(result.status).toBe('route_register_error')
    expect(result.diagnostics?.duplicatePaths).toEqual(['/system/menu'])
    expect(router.resolve('/system/menu').name).toBe('NotFound')
    expect(menuState.useMenuRouteState().loaded).toBe(false)
    expect(menuState.useMenuRouteState().error).toContain('菜单路由配置存在无效路径')
  })
})
