import { shallowMount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ user: { value: null as any }, fetch: vi.fn(), error: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: mocks.user }) }))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@tiny-platform/identity-ui/api/user', () => ({ getCurrentUser: async () => ({ id: 7, username: 'alice' }) }))
vi.mock('@tiny-platform/identity-ui/api/security', () => ({ getSecurityStatus: async () => ({}) }))
vi.mock('@tiny-platform/identity-ui/api/scopedAvatar', () => ({ readOwnAvatar: async () => ({ present: false, blob: null }) }))
vi.mock('@tiny-platform/ui-infrastructure/utils/correlationId', () => ({ fetchWithCorrelationId: mocks.fetch }))
vi.mock('ant-design-vue', () => ({ message: { error: mocks.error } }))
import Profile from './Profile.vue'
const response = (id: number) => ({ ok: true, json: async () => ({ success: true, content: [{ id }], totalElements: 1 }) })
describe('personal login history current scope', () => {
  beforeEach(() => { vi.clearAllMocks(); mocks.user = ref({ id: 7, activeTenantId: 21, activeScopeType: 'TENANT', activeScopeId: 21, permissionsVersion: 'a' }) as any })
  it('discards an in-flight response after authorization changes', async () => {
    let resolve!: (value: unknown) => void
    mocks.fetch.mockReturnValue(new Promise(r => { resolve = r }))
    const wrapper = shallowMount(Profile)
    const vm = wrapper.vm as any
    const pending = vm.loadLoginHistory()
    mocks.user.value.permissionsVersion = 'b'
    await nextTick()
    resolve(response(1)); await pending
    expect(vm.loginHistory).toEqual([])
    expect(vm.loginHistoryPagination.total).toBe(0)
    expect(mocks.fetch.mock.calls[0][0]).not.toContain('userId')
    wrapper.unmount()
  })
  it('clears previously loaded history when the current request is denied', async () => {
    mocks.fetch.mockResolvedValueOnce(response(1)).mockResolvedValueOnce({ ok: false })
    const wrapper = shallowMount(Profile); await flushPromises()
    const vm = wrapper.vm as any
    await vm.loadLoginHistory(); expect(vm.loginHistory).toEqual([{ id: 1 }])
    await vm.loadLoginHistory(); expect(vm.loginHistory).toEqual([])
    expect(vm.loginHistoryPagination.total).toBe(0)
    wrapper.unmount()
  })
})
