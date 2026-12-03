// src/router/index.ts
import { createRouter, createWebHistory } from 'vue-router'
import { configureUiNavigation } from '@tiny-platform/ui-infrastructure/utils/navigation'
import type { NavigationGuard, RouteLocationRaw } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import logger from '@tiny-platform/ui-infrastructure/utils/logger' // 引入日志工具
import { getCurrentCorrelationId } from '@tiny-platform/ui-infrastructure/utils/correlationId'
import { useMenuRouteState } from './menuState'
import { visibleBusinessRoute } from './menuVisibility'
import { getLoginMode } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { isBootReady } from '@/bootstrap/bootState'
import {
  acceptsMenuReferencePath,
  buildBootstrapRoute,
  buildLoginRoute,
  isBootstrapBypassPath,
  isLoginPath,
} from './routePolicy'
import {
  buildPlatformAuditTabPath,
  buildPlatformDictTabPath,
  buildPlatformProcessTabPath,
  buildPlatformRoleConstraintTabPath,
  buildPlatformUserTabPath,
  buildPlatformSchedulingQuery,
  buildPlatformSchedulingTabPath,
  inferPlatformSchedulingTabFromPath,
  inferPlatformProcessTabFromPath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import { builtinTinyUiModules } from '@/modules/builtins'

const menuRouteState = useMenuRouteState()
// 路由配置
const routes = [
  ...builtinTinyUiModules.flatMap((module) => module.rootRoutes ?? []),
  // 登录页不使用主布局
  
  {
    path: '/bootstrap',
    name: 'Bootstrap',
    component: () => import('@/views/bootstrap/BootstrapView.vue'),
    meta: {
      title: '系统启动',
      requiresAuth: false,
      requiresPermission: false,
      bootstrapRoute: true,
    },
  },
  
  
  // 错误页面保持独立（不需要主布局，全屏显示）
  {
    path: '/exception/401',
    name: 'Error401',
    component: () => import('@/views/exception/401.vue'),
    meta: { title: '401', requiresAuth: false },
  },
  {
    path: '/exception/400',
    name: 'Error400',
    component: () => import('@/views/exception/400.vue'),
    meta: { title: '400', requiresAuth: false }, // 允许未登录用户看到 400 错误
  },
  {
    path: '/exception/403',
    name: 'Error403',
    component: () => import('@/views/exception/403.vue'),
    meta: { title: '403', requiresAuth: false }, // 允许未登录用户看到 403 错误
  },
  {
    path: '/exception/404',
    name: 'Error404',
    component: () => import('@/views/exception/404.vue'),
    meta: { title: '404', requiresAuth: false }, // 允许未登录用户看到 404 错误
  },
  {
    path: '/exception/500',
    name: 'Error500',
    component: () => import('@/views/exception/500.vue'),
    meta: { title: '500', requiresAuth: false }, // 允许未登录用户看到 500 错误
  },
  {
    path: '/exception/503',
    name: 'Error503',
    component: () => import('@/views/exception/503.vue'),
    meta: { title: '503', requiresAuth: false }, // 允许未登录用户看到 503 错误
  },
  // 主框架路由，所有需要布局的页面作为子路由
  {
    path: '/',
    name: 'mainLayout', // 给主布局路由命名，便于动态添加子路由
    component: () => import('@/layouts/BasicLayout.vue'),
    children: [
      {
        path: '',
        name: 'Home',
        component: () => import('@/views/HomeView.vue'),
        meta: { requiresAuth: true, title: '工作台', accountBaseline: true },
      },
      ...builtinTinyUiModules.flatMap((module) => module.routes ?? []),
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      // {
      //   path: 'about',
      //   name: 'About',
      //   component: AboutView,
      //   meta: { requiresAuth: true, title: '分析页' },
      // },
      // {
      //   path: 'modeling',
      //   name: 'modeling',
      //   component: Modeling,
      //   meta: { requiresAuth: true, title: '流程建模' },
      // },
      // {
      //   path: 'definition',
      //   name: 'definition',
      //   component: Definition,
      //   meta: { requiresAuth: true, title: '流程定义' },
      // },
      // {
      //   path: 'deployment',
      //   name: 'deployment',
      //   component: Deployment,
      //   meta: { requiresAuth: true, title: '流程部署' },
      // },
      // {
      //   path: 'instance',
      //   name: 'instance',
      //   component: () => import('@/views/process/Instance.vue'),
      //   meta: { requiresAuth: true, title: '流程实例' },
      // },

      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      
      // 菜单路由将在动态加载时添加，这里先留空
    ],
  },
  // 全局兜底占位路由：保留守卫重试动态菜单路由的机会，避免首次刷新动态页时被 redirect 抢先吞掉。
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/exception/404.vue'),
    meta: { requiresAuth: true, title: '404' },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

const authContext = useAuth()
configureUiNavigation(router, acceptsMenuReferencePath)

function resolvePlatformRuntimeBridgePath(path: string): string | null {
  if (path.startsWith('/platform/scheduling') || path.startsWith('/platform/process')) {
    return null
  }
  if (path.startsWith('/scheduling')) {
    if (path.startsWith('/scheduling/chain/detail') || path.startsWith('/scheduling/chain/history') || path.startsWith('/scheduling/chain/detail') || path.startsWith('/scheduling/chain/history')) {
      return `/platform${path}`
    }
    return buildPlatformSchedulingTabPath(inferPlatformSchedulingTabFromPath(path))
  }
  if (path.startsWith('/process')) {
    return buildPlatformProcessTabPath(inferPlatformProcessTabFromPath(path))
  }
  return null
}

export const authGuard: NavigationGuard = async (to) => {
  if (isBootstrapBypassPath(to.path)) {
    if (isLoginPath(to.path)) {
      if (authContext.isAuthenticated.value) {
        return isBootReady() && menuRouteState.loaded ? '/' : buildBootstrapRoute('/')
      }
    }
    return true
  }

  if (!isBootReady() || !menuRouteState.loaded) {
    return buildBootstrapRoute(to.fullPath || '/')
  }

  if (!authContext.isAuthenticated.value) {
    return buildLoginRoute(to.fullPath || '/')
  }

  return true
}

export const platformRuntimeBridgeGuard: NavigationGuard = async (to) => {
  if (isBootstrapBypassPath(to.path)) {
    return true
  }
  if (!isBootReady() || !menuRouteState.loaded || !authContext.isAuthenticated.value) {
    return true
  }
  if (getLoginMode() !== 'PLATFORM' || to.meta?.menuInfo?.contentPage) {
    return true
  }

  const bridgePath = resolvePlatformRuntimeBridgePath(to.path)
  if (!bridgePath) {
    return true
  }

  return {
    path: bridgePath,
    query: bridgePath.startsWith('/platform/scheduling')
      ? buildPlatformSchedulingQuery(to.query)
      : {},
    replace: true,
  } satisfies RouteLocationRaw
}

export const dynamicRoutesGuard: NavigationGuard = async (to, from) => {
  if (isBootstrapBypassPath(to.path)) {
    return true
  }

  if (!isBootReady() || !menuRouteState.loaded || !authContext.isAuthenticated.value) {
    return true
  }

  const needRetry = to.matched.length === 0 || to.name === 'NotFound'
  if (needRetry) {
    logger.warn('[Router] 路由未找到，跳转到 404 页面:', to.fullPath)
    const correlationId = getCurrentCorrelationId()
    return {
      path: '/exception/404',
      query: {
        from: from.fullPath || from.path || document.referrer || undefined,
        path: to.fullPath || to.path,
        message: `路由未找到: ${to.fullPath}`,
        correlationId: correlationId || undefined,
      },
      replace: true,
    } satisfies RouteLocationRaw
  }

  // Account self-service is registered by the identity module, not a business menu grant.
  // Authentication/bootstrap still run above; each self API enforces its own PBAC policy.
  if (to.meta.selfService !== true && !visibleBusinessRoute(to.path, menuRouteState.menus)) {
    return { path: '/exception/403', query: { from: to.fullPath, message: '当前服务端菜单未开放此页面' }, replace: true }
  }

  return true
}

router.beforeEach(authGuard)
router.beforeEach(platformRuntimeBridgeGuard)
router.beforeEach(dynamicRoutesGuard)

export default router
