import type { RouteRecordRaw } from 'vue-router'
import { buildPlatformRoleConstraintTabPath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'platform/policies',
        name: 'PlatformPolicyProposals',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/policies/PolicyProposals.vue'),
        meta: { requiresAuth: true, title: '策略发布' },
      },
{
        path: 'platform/roles',
        alias: ['platform/template-roles'],
        name: 'PlatformRoles',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/template-roles/TemplateRoles.vue'),
        meta: { requiresAuth: true, title: '平台角色治理' },
      },
{
        path: 'platform/role-assignment-requests',
        name: 'PlatformRoleAssignmentRequests',
        component: () =>
          import('@tiny-platform/access-control-ui/pages/platform/role-assignment-requests/PlatformRoleApprovals.vue'),
        meta: { requiresAuth: true, title: '平台角色赋权审批' },
      },
{
        path: 'platform/role-constraints',
        name: 'PlatformRoleConstraints',
        redirect: () => ({
          path: buildPlatformRoleConstraintTabPath('hierarchy'),
          query: {},
        }),
        meta: { requiresAuth: true, title: '平台 RBAC3 约束' },
      },
{
        path: 'platform/role-constraints/hierarchy',
        name: 'PlatformRoleConstraintHierarchy',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/role-constraints/PlatformRoleConstraints.vue'),
        meta: { requiresAuth: true, title: '平台角色继承' },
      },
{
        path: 'platform/role-constraints/mutex',
        name: 'PlatformRoleConstraintMutex',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/role-constraints/PlatformRoleConstraints.vue'),
        meta: { requiresAuth: true, title: '平台互斥约束' },
      },
{
        path: 'platform/role-constraints/prerequisite',
        name: 'PlatformRoleConstraintPrerequisite',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/role-constraints/PlatformRoleConstraints.vue'),
        meta: { requiresAuth: true, title: '平台先决条件' },
      },
{
        path: 'platform/role-constraints/cardinality',
        name: 'PlatformRoleConstraintCardinality',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/role-constraints/PlatformRoleConstraints.vue'),
        meta: { requiresAuth: true, title: '平台基数限制' },
      },
{
        path: 'platform/role-constraints/violations',
        name: 'PlatformRoleConstraintViolations',
        component: () => import('@tiny-platform/access-control-ui/pages/platform/role-constraints/PlatformRoleConstraints.vue'),
        meta: { requiresAuth: true, title: '平台违规记录' },
      }
]
