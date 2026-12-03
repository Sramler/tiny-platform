import { createRouterMatcher, type Router, type RouterMatcher } from 'vue-router'

let activeRouter: Router | undefined
let acceptsPageDocument: ((path: string) => boolean) | undefined
const frameworkMatchers = new WeakMap<Router, RouterMatcher>()
export function configureUiNavigation(router: Router, acceptsReferencePath?: (path: string) => boolean): void {
  activeRouter = router
  acceptsPageDocument = acceptsReferencePath
}
/** References use an exact stored URL; framework routes keep their own components and access rules. */
export function referenceRouteError(path: string, router = activeRouter): string | undefined {
  const segments = path.split('/')
  if (segments.shift() !== '' || !segments.length || segments.some(segment =>
    !/^[A-Za-z0-9._~-]+$/.test(segment) || segment === '.' || segment === '..')) {
    return '请输入固定的站内路由，每段使用英文字母、数字、点、短横线、下划线或波浪号。'
  }
  if (!router) return
  if (router === activeRouter && acceptsPageDocument && !acceptsPageDocument(path)) {
    return '此地址由系统或后端使用，请选择可直接打开的页面地址，例如 /system/team-roles。'
  }
  let matcher = frameworkMatchers.get(router)
  if (!matcher) {
    matcher = createRouterMatcher(router.options.routes, router.options)
    frameworkMatchers.set(router, matcher)
  }
  // A currently registered menu may otherwise mask a framework route with parameters.
  const builtIn = matcher.resolve({ path }, router.currentRoute.value).matched.at(-1)
  const current = router.resolve(path).matched.at(-1)
  if ([builtIn, current].some(match => match && match.name !== 'NotFound' && !match.meta.dynamicMenuRoute)) {
    return '此地址已由系统路由使用，请为引用页签选择其他地址。'
  }
}
function requireRouter(): Router {
  if (!activeRouter) throw new Error('UI navigation has not been configured')
  return activeRouter
}
export default {
  get currentRoute() { return requireRouter().currentRoute },
  push: ((...args) => requireRouter().push(...args)) as Router['push'],
  replace: ((...args) => requireRouter().replace(...args)) as Router['replace'],
}
