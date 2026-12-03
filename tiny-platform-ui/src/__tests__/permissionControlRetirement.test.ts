import { describe, expect, it } from 'vitest'
import { layoutRoutes } from '@tiny-platform/access-control-ui/routes'
import * as permissionApi from '@tiny-platform/access-control-ui/api/permission'

describe('unregistered legacy permission control retirement', () => {
  it('keeps formal governance routes without exposing the duplicate orphan page', () => {
    expect(layoutRoutes.some(route => route.path === 'platform/permissions' || route.name === 'PlatformPermissions')).toBe(false)
    expect(layoutRoutes.some(route => route.path === 'platform/roles')).toBe(true)
    expect(layoutRoutes.some(route => route.path === 'platform/policies')).toBe(true)
  })
  it('retains shared permission readers, without unused orphan-page commands', () => {
    expect(permissionApi.getPermissionList).toBeTypeOf('function')
    expect(permissionApi.getPermissionOptions).toBeTypeOf('function')
    expect(permissionApi).not.toHaveProperty('updatePermissionEnabled')
    expect(permissionApi).not.toHaveProperty('getPermissionRoles')
  })
})
