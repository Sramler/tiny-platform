import { beforeEach, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { MenuItem } from '@tiny-platform/access-control-ui/api/menu'
import { generateMenuRoutes, registerDynamicMenuRoutes, routableMenuTree } from './dynamicRoutes'
import { reloadPermissionRoutes } from './permissionBootstrap'

const pages = vi.hoisted(() => {
  const ownPage = async () => ({ name: 'OwnPage' })
  const rolePage = async () => ({ name: 'RolePage' })
  const menuPage = async () => ({ name: 'MenuPage' })
  const resolve = vi.fn((key: string) => {
    if (key === '/views/role/role.vue') return rolePage
    if (key === '/views/menu/Menu.vue') return menuPage
    return ownPage
  })
  return { ownPage, rolePage, menuPage, resolve }
})
vi.mock('@/modules/registry', () => ({ resolveTinyUiPage: pages.resolve }))
vi.mock('@/modules/builtins', () => ({ resolveBuiltinTinyUiPage: () => null }))
vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => ({ default: { debug: vi.fn(), warn: vi.fn(), info: vi.fn(), error: vi.fn() } }))
const loadMenus = vi.hoisted(() => vi.fn())
vi.mock('./menuTreeLoader', () => ({ loadVerifiedMenuTree: loadMenus }))

const owner: MenuItem = { id: 318, name: 'resource', title: '资源管理', url: '/system/resource', type: 1, component: 'resource.vue' }
const tab: MenuItem = {
  id: 9420, parentId: 318, name: 'resource-tab', title: '业务页签', url: '/system/resource/tab',
  type: 1, presentation: 'TAB', hidden: true,
}
beforeEach(() => vi.clearAllMocks())

function makeRouter() {
  return createRouter({ history: createMemoryHistory(), routes: [
    { name: 'mainLayout', path: '/', component: {} },
    { name: 'protected', path: '/accounts/:id', component: {} },
    { name: 'NotFound', path: '/:pathMatch(.*)*', component: {} },
  ] })
}

it('keeps self-contained tabs independent while grouping workspace tags under the owning page', () => {
  const { routes, report } = generateMenuRoutes([{ ...owner, children: [{ ...tab, component: 'resource.vue' }] }])
  expect(report.duplicatePaths).toEqual([])
  expect(routes.map(r => r.path)).toEqual([owner.url, tab.url])
  expect(routes[0]?.meta?.navigationTabGroup).toBe('menu-page-318')
  expect(routes[1]?.meta?.navigationTabGroup).toBe(routes[0]?.meta?.navigationTabGroup)
  expect(routes[1]?.meta?.navigationTabTitle).toBe('资源管理')
  expect(routes[1]?.component).toBe(pages.ownPage)
  expect(routes[1]?.props).toBeUndefined()
})

it.each([
  ['/system/role', pages.rolePage],
  ['/system/menu', pages.menuPage],
] as const)('opens and reloads an authorized tab using %s without registering the source route', async (url, sourcePage) => {
  const projectedTab = { ...tab, contentPage: { id: 305, title: '内容来源', url } }
  for (const router of [makeRouter(), makeRouter()]) {
    const { routes, report } = generateMenuRoutes([{ ...owner, children: [projectedTab] }])
    expect(report.missingComponents).toEqual([])
    expect(routes[1]?.component).toBe(sourcePage)
    registerDynamicMenuRoutes(router, routes)
    await router.push(tab.url!)
    const current = router.currentRoute.value
    expect(current.meta.menuInfo).toEqual(projectedTab)
    expect(current.meta.navigationTabGroup).toBe('menu-page-318')
    expect(current.matched.at(-1)?.props.default).toEqual({ presentationPagePath: tab.url })
    expect(router.resolve(url).name).toBe('NotFound')
  }
})

it.each([
  {},
  { id: 0, title: '无效', url: '/system/role' },
  { id: 305, title: '未知', url: '/other' },
])('does not execute a local component or navigate to another page for a broken reference', (contentPage) => {
  const invalid = { ...tab, contentPage, component: 'another-component.vue', redirect: '/system/role' }
  const { routes, report } = generateMenuRoutes([{ ...owner, children: [invalid] }])
  expect(routes[1]?.component).toBeTypeOf('function')
  expect(routes[1]?.component).not.toBe(pages.ownPage)
  expect(routes[1]?.component).not.toBe(pages.rolePage)
  expect(routes[1]?.redirect).toBeUndefined()
  expect(pages.resolve.mock.calls).toEqual([['resource.vue']])
  expect(report.missingComponents).toEqual([])
})

it('cannot reuse a source as a top-level page or through a disabled tab', () => {
  const projected = { ...tab, contentPage: { id: 305, url: '/system/role' } }
  expect(generateMenuRoutes([projected]).routes[0]?.component).not.toBe(pages.rolePage)
  expect(generateMenuRoutes([{ ...owner, children: [{ ...projected, enabled: false }] }]).routes).toHaveLength(1)
})

it('updates the mounted content on rebinding and removes it on revocation, with query and hash intact', async () => {
  const router = makeRouter()
  const projected = (id: number, url: string) => [{ ...owner, children: [{ ...tab, contentPage: { id, url } }] }]
  registerDynamicMenuRoutes(router, generateMenuRoutes(projected(305, '/system/role')).routes)
  await router.push({ path: tab.url!, query: { filter: 'active' }, hash: '#current' })
  expect(router.currentRoute.value.matched.at(-1)?.components?.default).toMatchObject({ name: 'RolePage' })
  const fullPath = router.currentRoute.value.fullPath
  loadMenus.mockResolvedValueOnce({ menus: projected(306, '/system/menu'), source: 'network' })
  expect((await reloadPermissionRoutes(router)).status).toBe('ready')
  expect(router.currentRoute.value.matched.at(-1)?.components?.default).toMatchObject({ name: 'MenuPage' })
  expect(router.currentRoute.value.fullPath).toBe(fullPath)
  loadMenus.mockResolvedValueOnce({ menus: [owner], source: 'network' })
  expect((await reloadPermissionRoutes(router)).status).toBe('ready')
  expect(router.currentRoute.value.name).toBe('NotFound')
  expect(router.currentRoute.value.meta.menuInfo).toBeUndefined()
})

it('removes colliding reference entries from the registered routes and visible menu tree', () => {
  const router = makeRouter()
  const bad = ['/accounts/7', '/accounts/:id', '/role/../other', '/role/%2Fother', '/role/', '/role//child', '/目录/角色']
  // An old ordinary menu at a literal URL cannot mask a reserved parameterized route.
  router.addRoute('mainLayout', { path: '/accounts/7', component: {}, meta: { dynamicMenuRoute: true } })
  const projected = (url: string) => ({ ...tab, url, contentPage: { id: 305, url: '/system/role' } })
  const input = [{ ...owner, children: [...bad.map(projected), projected('/accounts/7/reports')] }]
  const tree = routableMenuTree(input, router)
  expect(tree[0]?.children?.map(child => child.url)).toEqual(['/accounts/7/reports'])
  registerDynamicMenuRoutes(router, generateMenuRoutes(tree).routes)
  expect(router.resolve('/accounts/7').meta.menuInfo).toBeUndefined()
  expect(router.resolve('/accounts/7/reports').meta.menuInfo?.contentPage?.url).toBe('/system/role')
})
