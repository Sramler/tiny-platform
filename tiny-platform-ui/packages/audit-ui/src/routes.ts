import type { RouteRecordRaw } from 'vue-router'
import { loadPlatformScheduling, platformSchedulingTabMeta } from '@tiny-platform/runtime-ui/routes'
import { buildPlatformAuditTabPath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'system/audit/authentication',
        name: 'AuthenticationAudit',
        component: () => import('@tiny-platform/audit-ui/pages/audit/AuthenticationAudit.vue'),
        meta: { requiresAuth: true, title: '认证审计' },
      },
{
        path: 'platform/audit',
        name: 'PlatformAudit',
        redirect: () => ({
          path: buildPlatformAuditTabPath('authentication'),
          query: {},
        }),
        meta: { requiresAuth: true, title: '平台审计治理' },
      },
{
        path: 'platform/audit/authentication',
        name: 'PlatformAuthenticationAudit',
        component: () => import('@tiny-platform/audit-ui/pages/platform/audit/PlatformAudit.vue'),
        meta: { requiresAuth: true, title: '平台登录审计' },
      },
{
        path: 'platform/audit/authorization',
        name: 'PlatformAuthorizationAudit',
        component: () => import('@tiny-platform/audit-ui/pages/platform/audit/PlatformAudit.vue'),
        meta: { requiresAuth: true, title: '平台授权审计' },
      },
{
        path: 'platform/scheduling/audit',
        name: 'PlatformSchedulingAudit',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台审计日志' },
      }
]
