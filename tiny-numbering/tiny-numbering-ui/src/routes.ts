import type { RouteRecordRaw } from 'vue-router'

export function createNumberingRoute(path = 'system/numbering'): RouteRecordRaw {
  return {
    path,
    name: 'NumberingRuleManagement',
    component: () => import('./pages/NumberingRuleManagement.vue'),
    meta: { requiresAuth: true, title: '编号规则' },
  }
}
