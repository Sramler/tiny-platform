import { beforeEach, expect, it, vi } from 'vitest'
const state = vi.hoisted(() => ({ user: { value: { id: '1', activeScopeType: 'PLATFORM', activeTenantId: '1', activeScopeId: '1', permissionsVersion: 'v1' } }, get: vi.fn(), patch: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: state.user }) }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: { get: state.get, patch: state.patch } }))
import { getRolePermissions, changeRolePermissions } from './role'
beforeEach(() => { vi.clearAllMocks(); state.user.value = { id: '1', activeScopeType: 'PLATFORM', activeTenantId: '1', activeScopeId: '1', permissionsVersion: 'v1' } })
it('shares concurrent reads but does not cache settled results', async () => {
 let resolve!: (ids:number[])=>void
 state.get.mockReturnValueOnce(new Promise(r=>resolve=r)).mockResolvedValueOnce([2])
 const a=getRolePermissions(1040), b=getRolePermissions('1040')
 expect(a).toBe(b); expect(state.get).toHaveBeenCalledTimes(1)
 resolve([1]); expect(await a).toEqual([1]); await b
 expect(await getRolePermissions(1040)).toEqual([2]); expect(state.get).toHaveBeenCalledTimes(2)
})
it('separates identity scope and authorization version', async () => {
 state.get.mockResolvedValue([1]); const reads=[getRolePermissions(1040)]
 for (const patch of [{id:'2'},{activeScopeType:'TENANT'},{activeTenantId:'2'},{activeScopeId:'2'},{permissionsVersion:'v2'}]) { Object.assign(state.user.value,patch); reads.push(getRolePermissions(1040)) }
 await Promise.all(reads); expect(state.get).toHaveBeenCalledTimes(6)
})
it('invalidates before and after writes including reads during mutation', async () => {
 let finish!:()=>void
 state.get.mockResolvedValue([1]); state.patch.mockReturnValue(new Promise<void>(r=>finish=r))
 const before=getRolePermissions(1040),write=changeRolePermissions(1040,{addPermissionIds:[],removePermissionIds:[1]}),during=getRolePermissions(1040)
 finish(); await write
 const after=getRolePermissions(1040); await Promise.all([before,during,after]); expect(state.get).toHaveBeenCalledTimes(3)
})
it('releases failed reads', async () => {
 state.get.mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce([1])
 await expect(getRolePermissions(1040)).rejects.toThrow('timeout'); expect(await getRolePermissions(1040)).toEqual([1])
})
