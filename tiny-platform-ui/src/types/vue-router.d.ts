import type { MenuItem } from '@tiny-platform/access-control-ui/api/menu'

declare module 'vue-router' {
  interface RouteMeta {
    title?: string
    navigationTabGroup?: string
    reusePageShell?: boolean
    requiresAuth?: boolean
    requiresPermission?: boolean
    requiresCompletedSecurity?: boolean
    bootstrapRoute?: boolean
    securityRoute?: boolean
    dynamicMenuRoute?: boolean
    menuInfo?: MenuItem
  }
}

export {}
