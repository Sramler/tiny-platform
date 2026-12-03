import type { RouteRecordRaw } from 'vue-router'
export const rootRoutes: RouteRecordRaw[] = [
{
    path: '/login',
    name: 'Login',
    component: () => import('@tiny-platform/identity-ui/pages/Login.vue'),
    meta: { title: '登录', requiresAuth: false, requiresPermission: false },
  },
{
    path: '/self/security/totp-bind',
    name: 'TotpBind',
    component: () => import('@tiny-platform/identity-ui/pages/security/TotpBind.vue'),
    meta: {
      title: '绑定二步验证',
      requiresAuth: true,
      requiresPermission: false,
      requiresCompletedSecurity: false,
      securityRoute: true,
    },
  },
{
    path: '/self/security/totp-verify',
    name: 'TotpVerify',
    component: () => import('@tiny-platform/identity-ui/pages/security/TotpVerify.vue'),
    meta: {
      title: '二步验证',
      requiresAuth: true,
      requiresPermission: false,
      requiresCompletedSecurity: false,
      securityRoute: true,
    },
  }
]
export const layoutRoutes: RouteRecordRaw[] = [
  { path: 'profile/center', name: 'Profile', component: () => import('./pages/Profile.vue'), meta: { requiresAuth: true, title: '个人资料' } },
  { path: 'profile/setting', name: 'ProfileSetting', component: () => import('./pages/Setting.vue'), meta: { requiresAuth: true, title: '个人设置' } },
  { path: 'tenant/memberships', name: 'TenantMemberships', component: () => import('./pages/user/TenantMemberships.vue'), meta: { requiresAuth: true, title: '租户成员' } },
{
        path: 'platform/token-debug',
        name: 'PlatformTokenDebug',
        component: () => import('@tiny-platform/identity-ui/pages/platform/token-debug/TokenDebug.vue'),
        meta: { requiresAuth: true, title: '平台 Token Decode 工具' },
      },
{
        path: 'platform/users',
        name: 'PlatformUsers',
        component: () => import('@tiny-platform/identity-ui/pages/platform/users/PlatformUsers.vue'),
        meta: { requiresAuth: true, title: '用户治理', navigationTabGroup: 'platform-users' },
      },
{
        path: 'platform/users/governance',
        name: 'PlatformUserGovernance',
        component: () => import('@tiny-platform/identity-ui/pages/platform/users/PlatformUsers.vue'),
        meta: { requiresAuth: true, title: '用户治理', navigationTabGroup: 'platform-users' },
      },
{
        path: 'platform/users/tenant-stewardship',
        name: 'PlatformTenantStewardship',
        component: () => import('@tiny-platform/identity-ui/pages/platform/users/PlatformUsers.vue'),
        meta: { requiresAuth: true, title: '用户治理', navigationTabGroup: 'platform-users' },
      }
]
