import type { RouteRecordRaw } from 'vue-router'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'platform/tenants',
        name: 'PlatformTenants',
        component: () => import('@tiny-platform/tenant-ui/pages/tenant/Tenant.vue'),
        meta: { requiresAuth: true, title: '平台租户治理' },
      },
{
        path: 'platform/tenants/:id',
        name: 'PlatformTenantDetail',
        component: () => import('@tiny-platform/tenant-ui/pages/platform/tenants/TenantDetail.vue'),
        meta: { requiresAuth: true, title: '平台租户详情' },
      }
]
