import type {
  TinyUiHostContext,
  TinyUiModule,
  TinyUiPageLoader,
} from '@tiny-platform/ui-contracts'
import type { RouteRecordRaw } from 'vue-router'

const modules = new Map<string, TinyUiModule>()
const pages = new Map<string, TinyUiPageLoader>()
const disposers = new Map<string, () => void>()

function normalizePageKey(key: string): string {
  return key.trim().replace(/^\/?views\//, '').replace(/^\//, '').toLowerCase()
}

function apiMajor(version: string): number {
  const major = Number.parseInt(version.split('.')[0] ?? '', 10)
  if (!Number.isInteger(major) || major < 1) throw new Error(`TinyUiModule apiVersion 非法: ${version}`)
  return major
}

function visitRoutes(
  routes: readonly RouteRecordRaw[],
  visit: (route: RouteRecordRaw) => void,
): void {
  for (const route of routes) {
    visit(route)
    if (route.children) visitRoutes(route.children, visit)
  }
}

export function orderTinyUiModules(input: readonly TinyUiModule[]): readonly TinyUiModule[] {
  const byId = new Map<string, TinyUiModule>()
  const routeNames = new Set<string>()
  const routePaths = new Set<string>()
  const pageKeys = new Set<string>()

  for (const module of input) {
    if (!module.id.trim()) throw new Error('TinyUiModule id 不能为空')
    if (byId.has(module.id)) throw new Error(`TinyUiModule 重复: ${module.id}`)
    apiMajor(module.apiVersion)
    byId.set(module.id, module)
    for (const page of module.pages ?? []) {
      for (const key of [page.key, ...(page.aliases ?? [])]) {
        const normalized = normalizePageKey(key)
        if (pageKeys.has(normalized)) throw new Error(`TinyUiPageContribution 重复: ${key}`)
        pageKeys.add(normalized)
      }
    }
    visitRoutes([...(module.rootRoutes ?? []), ...(module.routes ?? [])], (route) => {
      if (route.name != null) {
        const name = String(route.name)
        if (routeNames.has(name)) throw new Error(`TinyUiModule 路由名称重复: ${name}`)
        routeNames.add(name)
      }
      const path = route.path.trim()
      if (path && routePaths.has(path)) throw new Error(`TinyUiModule 路由路径重复: ${path}`)
      if (path) routePaths.add(path)
    })
  }

  for (const module of input) {
    for (const dependency of module.requires ?? []) {
      const target = byId.get(dependency.id)
      if (!target) throw new Error(`TinyUiModule 缺少依赖: ${module.id} -> ${dependency.id}`)
      if (dependency.apiMajor != null && apiMajor(target.apiVersion) !== dependency.apiMajor) {
        throw new Error(`TinyUiModule API 不兼容: ${module.id} -> ${dependency.id}@${dependency.apiMajor}`)
      }
    }
    for (const dependency of module.optionalDependencies ?? []) {
      const target = byId.get(dependency.id)
      if (target && dependency.apiMajor != null && apiMajor(target.apiVersion) !== dependency.apiMajor) {
        throw new Error(`TinyUiModule 可选依赖 API 不兼容: ${module.id} -> ${dependency.id}@${dependency.apiMajor}`)
      }
    }
    for (const incompatibleId of module.incompatibleWith ?? []) {
      if (byId.has(incompatibleId)) throw new Error(`TinyUiModule 冲突: ${module.id} x ${incompatibleId}`)
    }
  }

  const ordered: TinyUiModule[] = []
  const visiting = new Set<string>()
  const visited = new Set<string>()
  const visit = (module: TinyUiModule) => {
    if (visited.has(module.id)) return
    if (visiting.has(module.id)) throw new Error(`TinyUiModule 循环依赖: ${[...visiting, module.id].join(' -> ')}`)
    visiting.add(module.id)
    for (const dependency of module.requires ?? []) visit(byId.get(dependency.id)!)
    visiting.delete(module.id)
    visited.add(module.id)
    ordered.push(module)
  }
  input.forEach(visit)
  return ordered
}

export function registerTinyUiModules(input: readonly TinyUiModule[], host: TinyUiHostContext): void {
  orderTinyUiModules(input).forEach((module) => registerTinyUiModule(module, host))
}

export function registerTinyUiModule(module: TinyUiModule, host: TinyUiHostContext): void {
  if (modules.has(module.id)) {
    throw new Error(`TinyUiModule 重复注册: ${module.id}`)
  }
  const pending = new Map<string, TinyUiPageLoader>()
  for (const page of module.pages ?? []) {
    for (const key of [page.key, ...(page.aliases ?? [])]) {
      const normalized = normalizePageKey(key)
      if (pages.has(normalized) || pending.has(normalized)) {
        throw new Error(`TinyUiPageContribution 重复注册: ${key}`)
      }
      pending.set(normalized, page.load)
    }
  }
  module.configure?.(host)
  const cleanup = module.setup?.(host)
  modules.set(module.id, module)
  pending.forEach((load, key) => pages.set(key, load))
  disposers.set(module.id, () => {
    try { cleanup?.() } finally { module.dispose?.() }
  })
}

export function disposeTinyUiModules(): void {
  const errors: unknown[] = []
  for (const cleanup of [...disposers.values()].reverse()) {
    try { cleanup() } catch (error) { errors.push(error) }
  }
  disposers.clear()
  modules.clear()
  pages.clear()
  if (errors.length) throw new AggregateError(errors, 'UI module disposal failed')
}

export function getTinyUiModules(): readonly TinyUiModule[] {
  return [...modules.values()]
}

export function resolveTinyUiPage(component: string): TinyUiPageLoader | undefined {
  return pages.get(normalizePageKey(component))
}
