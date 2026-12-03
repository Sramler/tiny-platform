import type { RouteRecordRaw } from 'vue-router'
import { buildPlatformDictTabPath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'platform/dicts',
        name: 'PlatformDicts',
        redirect: () => ({
          path: buildPlatformDictTabPath('type'),
          query: {},
        }),
        meta: { requiresAuth: true, title: '平台字典管理' },
      },
{
        path: 'platform/dicts/type',
        name: 'PlatformDictTypes',
        component: () => import('@tiny-platform/dict-ui/pages/platform/dicts/index.vue'),
        meta: { requiresAuth: true, title: '平台字典类型' },
      },
{
        path: 'platform/dicts/item',
        name: 'PlatformDictItems',
        component: () => import('@tiny-platform/dict-ui/pages/platform/dicts/index.vue'),
        meta: { requiresAuth: true, title: '平台字典项' },
      },
{
        path: 'platform/dicts/overrides',
        name: 'PlatformDictOverrides',
        component: () => import('@tiny-platform/dict-ui/pages/platform/dicts/index.vue'),
        meta: { requiresAuth: true, title: '平台字典覆盖关系' },
      }
]
