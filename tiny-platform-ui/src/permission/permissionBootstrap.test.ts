import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Router } from 'vue-router'
const mocks = vi.hoisted(() => ({ load: vi.fn(), update: vi.fn(), generate: vi.fn(), register: vi.fn(), clear: vi.fn(), state: { loaded: true, menus: [{ id: '1', name: 'Fixture' }] } }))
vi.mock('./menuTreeLoader', () => ({ loadVerifiedMenuTree: mocks.load }))
vi.mock('@/router/menuState', () => ({ updateMenuRouteState: mocks.update, useMenuRouteState: () => mocks.state }))
vi.mock('./dynamicRoutes', () => ({ clearDynamicMenuRoutes: mocks.clear, generateMenuRoutes: mocks.generate,
  registerDynamicMenuRoutes: mocks.register, routableMenuTree: (menus: unknown[]) => menus }))
vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => ({ default: { info: vi.fn(), error: vi.fn() } }))
import { loadAndRegisterPermission, resetPermissionBootstrapState, hasVerifiedMenuChanges } from './permissionBootstrap'
import { MenuTreeHttpError } from '@tiny-platform/access-control-ui/api/menu'
import { ServiceRequestError } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'
const router = {} as Router
const response = { menus: [{ id: '1', name: 'Fixture' }], source: 'network' }
beforeEach(() => {
  resetPermissionBootstrapState(); vi.clearAllMocks()
  mocks.generate.mockReturnValue({ routes: [], report: { invalidUrls: [], missingComponents: [], duplicatePaths: [] } })
  mocks.register.mockReturnValue({ addedCount: 1, skippedCount: 0 })
})
describe('permission bootstrap invalidation', () => {
  it('removes previously registered routes and cached menu state when current menu access is forbidden', async () => {
    mocks.load.mockResolvedValueOnce(response)
    expect((await loadAndRegisterPermission(router)).status).toBe('ready')
    mocks.generate.mockClear(); mocks.register.mockClear(); mocks.clear.mockClear()
    mocks.load.mockRejectedValueOnce(new MenuTreeHttpError(403))
    expect((await loadAndRegisterPermission(router, { force: true })).status).toBe('menu_forbidden')
    expect(mocks.clear).toHaveBeenCalledTimes(1)
    expect(mocks.update).toHaveBeenLastCalledWith(expect.objectContaining({ loaded: false, loading: false, menus: [], etag: undefined, cacheSource: undefined }))
    expect(mocks.generate).not.toHaveBeenCalled(); expect(mocks.register).not.toHaveBeenCalled()
  })
  it.each([new MenuTreeHttpError(401), new MenuTreeHttpError(500), new Error('HTTP 403 text is not a status'), new TypeError('Failed to fetch')])('does not classify other errors as menu denial: %s', async (error) => {
    mocks.load.mockRejectedValueOnce(error)
    expect((await loadAndRegisterPermission(router)).status).toBe('menu_error')
    expect(mocks.register).not.toHaveBeenCalled()
  })
  it('reports a menu deadline without registering unverified routes and rechecks on retry', async () => {
    mocks.load.mockRejectedValueOnce(new ServiceRequestError('timeout', '菜单加载超时')).mockResolvedValueOnce(response)
    expect(await loadAndRegisterPermission(router)).toEqual({ status: 'menu_timeout', message: '菜单加载超时' })
    expect(mocks.update).toHaveBeenLastCalledWith(expect.objectContaining({ loading: false, loaded: false }))
    expect(mocks.register).not.toHaveBeenCalled()
    expect((await loadAndRegisterPermission(router)).status).toBe('ready')
    expect(mocks.load).toHaveBeenCalledTimes(2)
    expect(mocks.register).toHaveBeenCalledTimes(1)
  })
  it('cannot restore routes or menu state after a runtime reset', async () => {
    let complete!: (value: unknown) => void
    mocks.load.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
    const pending = loadAndRegisterPermission(router)
    resetPermissionBootstrapState(); mocks.update.mockClear()
    complete(response)
    expect(await pending).toEqual({ status: 'stale' })
    expect(mocks.register).not.toHaveBeenCalled(); expect(mocks.update).not.toHaveBeenCalled()
  })
  it('older completion cannot clear the newer in-flight request or replace its routes', async () => {
    let first!: (value: unknown) => void; let second!: (value: unknown) => void
    mocks.load.mockImplementationOnce(() => new Promise(resolve => { first = resolve }))
      .mockImplementationOnce(() => new Promise(resolve => { second = resolve }))
    const old = loadAndRegisterPermission(router)
    const current = loadAndRegisterPermission(router, { force: true })
    first(response); expect((await old).status).toBe('stale')
    expect(loadAndRegisterPermission(router)).toBe(current)
    second(response); expect((await current).status).toBe('ready')
    expect(mocks.register).toHaveBeenCalledTimes(1)
  })
  it('a stale network failure cannot overwrite current menu state', async () => {
    let reject!: (error: Error) => void
    mocks.load.mockImplementationOnce(() => new Promise((_, fail) => { reject = fail }))
    const pending = loadAndRegisterPermission(router)
    resetPermissionBootstrapState(); mocks.update.mockClear()
    reject(new Error('old request'))
    expect((await pending).status).toBe('stale'); expect(mocks.update).not.toHaveBeenCalled()
  })
})

it('does not rebuild routes when a reconnect rechecks unchanged menus', async () => {
  mocks.load.mockResolvedValue({ ...response, etag: 'new-version' })
  expect(await hasVerifiedMenuChanges(router)).toBe(false)
  expect(mocks.clear).not.toHaveBeenCalled()
  expect(mocks.register).not.toHaveBeenCalled()
  expect(mocks.update).toHaveBeenCalledWith(expect.objectContaining({ etag: 'new-version' }))
})
it('detects real revocation and propagates verification failure', async () => {
  mocks.load.mockResolvedValue({ menus: [], source: 'network' })
  expect(await hasVerifiedMenuChanges(router)).toBe(true)
  mocks.load.mockRejectedValue(new MenuTreeHttpError(403))
  await expect(hasVerifiedMenuChanges(router)).rejects.toThrow()
})
