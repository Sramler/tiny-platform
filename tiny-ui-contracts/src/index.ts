import type { RouteRecordRaw } from 'vue-router'

export type TinyUiPrincipal = Record<string, unknown>
export type TinyUiPageLoader = () => Promise<unknown>

export interface TinyUiRequestClient {
  get<T = unknown>(url: string, config
  ?: Record<string, unknown>): Promise<T>
  post<T = unknown>(url: string, data?: unknown, config?: Record<string, unknown>): Promise<T>
  put<T = unknown>(url: string, data?: unknown, config?: Record<string, unknown>): Promise<T>
  delete<T = unknown>(url: string, config?: Record<string, unknown>): Promise<T>
}

export interface TinyUiCapability<T> {
  readonly key: symbol
  readonly name: string
  readonly type?: (value: T) => T
}

export function createTinyUiCapability<T>(name: string): TinyUiCapability<T> {
  return { key: Symbol.for(name), name }
}

export class TinyUiCapabilities {
  private readonly values = new Map<symbol, unknown>()

  provide<T>(token: TinyUiCapability<T>, value: T): this {
    if (this.values.has(token.key)) throw new Error(`Duplicate UI capability: ${token.name}`)
    this.values.set(token.key, value)
    return this
  }

  require<T>(token: TinyUiCapability<T>): T {
    if (!this.values.has(token.key)) throw new Error(`Missing UI capability: ${token.name}`)
    return this.values.get(token.key) as T
  }
}

export interface TinyUiHostContext {
  request: TinyUiRequestClient
  getCurrentPrincipal(): TinyUiPrincipal | null
  getAuthorities(): readonly string[]
  capabilities: TinyUiCapabilities
}

export interface TinyUiPageContribution {
  /** Stable backend menu component key, without a host source path. */
  key: string
  load: TinyUiPageLoader
  aliases?: readonly string[]
}

export interface TinyUiModuleDependency {
  id: string
  /** Compatible module API major, for example `1`. */
  apiMajor?: number
}

export interface TinyUiModule {
  id: string
  /** Public module contract version. Major changes are breaking. */
  apiVersion: string
  requires?: readonly TinyUiModuleDependency[]
  optionalDependencies?: readonly TinyUiModuleDependency[]
  incompatibleWith?: readonly string[]
  configure?(host: TinyUiHostContext): void
  setup?(host: TinyUiHostContext): void | (() => void)
  dispose?(): void
  permissions?: readonly string[]
  navigation?: readonly { page: string; title: string }[]
  featureFlags?: readonly string[]
  routes?: readonly RouteRecordRaw[]
  rootRoutes?: readonly RouteRecordRaw[]
  pages?: readonly TinyUiPageContribution[]
}
