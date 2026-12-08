import { afterEach, describe, expect, it, vi } from 'vitest'
import { TinyUiCapabilities } from '@tiny-platform/ui-contracts'
import type { TinyUiHostContext, TinyUiModule } from '@tiny-platform/ui-contracts'
import {
  disposeTinyUiModules,
  getTinyUiModules,
  orderTinyUiModules,
  registerTinyUiModules,
  resolveTinyUiPage,
} from './registry'
import { builtinTinyUiModules, resolveBuiltinTinyUiPage } from './builtins'
import { tinyUiPageKey } from '@tiny-platform/ui-contracts/localModule'

const host: TinyUiHostContext = {
  request: {} as TinyUiHostContext['request'],
  getCurrentPrincipal: () => null,
  getAuthorities: () => [],
  capabilities: new TinyUiCapabilities(),
}

const moduleOf = (id: string, overrides: Partial<TinyUiModule> = {}): TinyUiModule => ({
  id,
  apiVersion: '1.0.0',
  ...overrides,
})

afterEach(() => disposeTinyUiModules())

describe('TinyUiModule contract registry', () => {
  it.each([
    ['./pages/user/User.vue', 'user/User.vue'],
    ['pages/user/User.vue', 'user/User.vue'],
    ['/repo/packages/identity-ui/src/pages/user/User.vue', 'user/User.vue'],
    ['C:\\repo\\src\\pages\\user\\User.vue?import', 'user/User.vue'],
  ])('normalizes workspace glob path %s', (path, expected) => {
    expect(tinyUiPageKey(path)).toBe(expected)
  })

  it('accepts the complete built-in module manifest', () => {
    expect(orderTinyUiModules(builtinTinyUiModules)).toHaveLength(builtinTinyUiModules.length)
    expect(
      builtinTinyUiModules.find(({ id }) => id === 'dict')?.pages?.map(({ key }) => key),
    ).toContain('platform/dicts/index.vue')
    expect(
      builtinTinyUiModules
        .find(({ id }) => id === 'platform-runtime')
        ?.pages?.find(({ key }) => key === 'runtime/PlatformProcessModule.vue')
        ?.aliases,
    ).toContain('platform/runtime/PlatformProcessModule.vue')
  })

  it.each([
    '/views/audit/AuthenticationAudit.vue',
    '/views/audit/AuthorizationAudit.vue',
    '/views/constraint/RoleConstraint.vue',
    '/views/datascope/DataScope.vue',
    '/views/dict/index.vue',
    '/views/export/ExportTask.vue',
    '/views/export/testData.vue',
    '/views/idempotent/Overview.vue',
    '/views/menu/Menu.vue',
    '/views/numbering/NumberingRuleManagement.vue',
    '/views/org/Organization.vue',
    '/views/platform/dicts/index.vue',
    '/views/platform/role-assignment-requests/PlatformRoleApprovals.vue',
    '/views/platform/role-constraints/PlatformRoleConstraints.vue',
    '/views/platform/runtime/PlatformProcessModule.vue',
    '/views/platform/runtime/PlatformSchedulingModule.vue',
    '/views/platform/token-debug/TokenDebug.vue',
    '/views/platform/users/PlatformUsers.vue',
    '/views/process/Definition.vue',
    '/views/process/Deployment.vue',
    '/views/process/Instance.vue',
    '/views/process/Modeling.vue',
    '/views/process/task.vue',
    '/views/Profile.vue',
    '/views/resource/resource.vue',
    '/views/role/role.vue',
    '/views/scheduling/Audit.vue',
    '/views/scheduling/Chain.vue',
    '/views/scheduling/ChainHistory.vue',
    '/views/scheduling/Cluster.vue',
    '/views/scheduling/ExecutionLog.vue',
    '/views/scheduling/Task.vue',
    '/views/scheduling/TaskType.vue',
    '/views/Setting.vue',
    '/views/tenant/Tenant.vue',
    '/views/user/User.vue',
  ])('resolves a persisted modular menu component: %s', (component) => {
    expect(resolveBuiltinTinyUiPage(component)).toBeTypeOf('function')
  })

  it('orders required dependencies before consumers and disposes in reverse order', () => {
    const events: string[] = []
    const base = moduleOf('base', { setup: () => { events.push('base:setup'); return () => events.push('base:cleanup') } })
    const feature = moduleOf('feature', {
      requires: [{ id: 'base', apiMajor: 1 }],
      setup: () => { events.push('feature:setup'); return () => events.push('feature:cleanup') },
    })

    registerTinyUiModules([feature, base], host)
    expect(getTinyUiModules().map(({ id }) => id)).toEqual(['base', 'feature'])
    disposeTinyUiModules()
    expect(events).toEqual(['base:setup', 'feature:setup', 'feature:cleanup', 'base:cleanup'])
  })

  it.each([
    [[moduleOf('a', { requires: [{ id: 'missing' }] })], '缺少依赖'],
    [[moduleOf('a', { requires: [{ id: 'b' }] }), moduleOf('b', { requires: [{ id: 'a' }] })], '循环依赖'],
    [[moduleOf('a', { requires: [{ id: 'b', apiMajor: 2 }] }), moduleOf('b')], 'API 不兼容'],
    [[moduleOf('a', { incompatibleWith: ['b'] }), moduleOf('b')], '冲突'],
  ])('rejects invalid module graphs', (input, message) => {
    expect(() => orderTinyUiModules(input as TinyUiModule[])).toThrow(message as string)
  })

  it('rejects duplicate page keys and route identities before setup side effects', () => {
    const setup = vi.fn()
    const load = vi.fn(async () => ({}))
    const first = moduleOf('first', { pages: [{ key: 'user/List.vue', load }], routes: [{ path: 'users', name: 'Users', component: {} }] })
    const second = moduleOf('second', { pages: [{ key: '/views/user/list.vue', load }], routes: [{ path: 'other', name: 'Users', component: {} }], setup })

    expect(() => registerTinyUiModules([first, second], host)).toThrow(/重复/)
    expect(setup).not.toHaveBeenCalled()
  })

  it('registers aliases and resolves their lazy page loader', () => {
    const load = vi.fn(async () => ({ default: {} }))
    registerTinyUiModules([moduleOf('identity', { pages: [{ key: 'identity/User.vue', aliases: ['/views/user/User.vue'], load }] })], host)
    expect(resolveTinyUiPage('views/user/User.vue')).toBe(load)
  })
})
