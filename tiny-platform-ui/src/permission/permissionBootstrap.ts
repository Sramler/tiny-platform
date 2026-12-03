import type { Router } from 'vue-router'
import type { MenuItem } from '@tiny-platform/access-control-ui/api/menu'
import { MenuTreeHttpError } from '@tiny-platform/access-control-ui/api/menu'
import logger from '@tiny-platform/ui-infrastructure/utils/logger'
import { ServiceRequestError } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'
import { useMenuRouteState, updateMenuRouteState } from '@/router/menuState'
import { loadVerifiedMenuTree } from './menuTreeLoader'
import {
  clearDynamicMenuRoutes,
  generateMenuRoutes,
  registerDynamicMenuRoutes,
  routableMenuTree,
  type DynamicMenuRouteReport,
} from './dynamicRoutes'

export type PermissionResultStatus = 'stale' | 'ready' | 'empty_menu' | 'menu_forbidden' | 'menu_timeout' | 'menu_error' | 'route_register_error'

export interface PermissionBootstrapResult {
  status: PermissionResultStatus
  message?: string
  menus?: MenuItem[]
  cacheSource?: 'network' | 'verified_cache'
  etag?: string
  addedCount?: number
  skippedCount?: number
  diagnostics?: PermissionBootstrapDiagnostics
}

export type PermissionBootstrapDiagnostics = DynamicMenuRouteReport & {
  staticRouteConflicts?: string[]
}

let permissionLoading: Promise<PermissionBootstrapResult> | null = null
let permissionGeneration = 0

async function doLoadAndRegisterPermission(router: Router, generation: number): Promise<PermissionBootstrapResult> {
  updateMenuRouteState({ loading: true, loaded: false, error: null })

  try {
    const menuTreeResult = await loadVerifiedMenuTree()
    if (generation !== permissionGeneration) return { status: 'stale' }
    const menus = Array.isArray(menuTreeResult.menus) ? routableMenuTree(menuTreeResult.menus, router) : []
    if (!Array.isArray(menus) || menus.length === 0) {
      const message = '当前账号没有可用的业务菜单'
      updateMenuRouteState({
        loading: false,
        loaded: false,
        error: message,
        menus: [],
        lastLoadedAt: Date.now(),
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
      })
      return { status: 'empty_menu', message, menus: [], cacheSource: menuTreeResult.source, etag: menuTreeResult.etag }
    }

    const generated = generateMenuRoutes(menus)
    const routes = generated.routes
    const { report } = generated

    if (
      report.invalidUrls.length ||
      report.missingComponents.length ||
      report.duplicatePaths.length
    ) {
      const message = '菜单路由配置存在无效路径、缺失组件或重复路径，已阻断业务区访问'
      logger.error('[Permission] 菜单路由配置校验失败:', report)
      updateMenuRouteState({
        loading: false,
        loaded: false,
        error: message,
        menus,
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
      })
      return {
        status: 'route_register_error',
        message,
        menus,
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
        diagnostics: report,
      }
    }

    try {
      const { addedCount, skippedCount, staticRouteConflicts } = registerDynamicMenuRoutes(
        router,
        routes,
      )
      updateMenuRouteState({
        loading: false,
        loaded: true,
        error: null,
        menus,
        lastLoadedAt: Date.now(),
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
      })
      logger.info(`[Permission] 菜单权限加载完成: 新增 ${addedCount} 个，跳过 ${skippedCount} 个`)
      return {
        status: 'ready',
        menus,
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
        addedCount,
        skippedCount,
        diagnostics: {
          ...report,
          staticRouteConflicts,
        },
      }
    } catch (error) {
      const message = '动态路由注册失败，已阻断业务区访问'
      logger.error('[Permission] 动态路由注册失败:', error)
      updateMenuRouteState({
        loading: false,
        loaded: false,
        error: message,
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
      })
      return {
        status: 'route_register_error',
        message,
        menus,
        cacheSource: menuTreeResult.source,
        etag: menuTreeResult.etag,
      }
    }
  } catch (error) {
    if (generation !== permissionGeneration) return { status: 'stale' }
    if (error instanceof ServiceRequestError && error.code === 'timeout') {
      updateMenuRouteState({ loading: false, loaded: false, error: error.message })
      return { status: 'menu_timeout', message: error.message }
    }
    if (error instanceof MenuTreeHttpError && error.status === 403) {
      const message = '当前账号无法读取菜单'
      clearDynamicMenuRoutes()
      updateMenuRouteState({ loading: false, loaded: false, error: message, menus: [], cacheSource: undefined, etag: undefined })
      return { status: 'menu_forbidden', message }
    }
    const message = error instanceof Error ? error.message : '菜单权限加载失败'
    logger.error('[Permission] 菜单权限加载失败:', error)
    updateMenuRouteState({ loading: false, loaded: false, error: message })
    return { status: 'menu_error', message }
  }
}

export function loadAndRegisterPermission(
  router: Router,
  options: { force?: boolean } = {},
): Promise<PermissionBootstrapResult> {
  if (!options.force && permissionLoading) {
    return permissionLoading
  }
  const generation = ++permissionGeneration
  const pending = doLoadAndRegisterPermission(router, generation).finally(() => {
    if (permissionLoading === pending) permissionLoading = null
  })
  permissionLoading = pending
  return pending
}

export async function reloadPermissionRoutes(router: Router): Promise<PermissionBootstrapResult> {
  const result = await loadAndRegisterPermission(router, { force: true })
  if (result.status === 'ready') {
    // Vue Router keeps the mounted record until navigation, even after its source changes or disappears.
    const { path, query, hash } = router.currentRoute.value
    await router.replace({ path, query, hash, force: true })
  }
  return result
}

export function resetPermissionBootstrapState(): void {
  ++permissionGeneration
  permissionLoading = null
  clearDynamicMenuRoutes()
  updateMenuRouteState({
    loading: false,
    loaded: false,
    error: null,
    menus: [],
    lastLoadedAt: undefined,
    cacheSource: undefined,
    etag: undefined,
  })
}

/** Reconnects and scope-wide hints are not evidence that this user's routes changed. */
export async function hasVerifiedMenuChanges(router: Router): Promise<boolean> {
  const generation = permissionGeneration
  const verified = await loadVerifiedMenuTree()
  if (generation !== permissionGeneration) return false
  const current = useMenuRouteState()
  if (!current.loaded || JSON.stringify(current.menus) !== JSON.stringify(routableMenuTree(verified.menus, router))) return true
  updateMenuRouteState({ lastLoadedAt: Date.now(), etag: verified.etag, cacheSource: verified.source })
  return false
}
