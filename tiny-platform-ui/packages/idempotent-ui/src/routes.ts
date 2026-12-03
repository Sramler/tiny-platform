import type { RouteRecordRaw } from 'vue-router'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'ops/idempotent',
        name: 'IdempotentOverview',
        component: () => import('@tiny-platform/idempotent-ui/pages/idempotent/Overview.vue'),
        meta: { requiresAuth: true, title: '幂等治理' },
      }
]
