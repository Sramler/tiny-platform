import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), delete: vi.fn() }))
vi.mock('../utils/request', () => ({ default: api }))
vi.mock('../auth/auth', () => ({ useAuth: () => ({ user: ref({ userId: 1481, activeScopeType: 'PLATFORM' }) }) }))
vi.mock('ant-design-vue', () => ({ message: { success: vi.fn() } }))
import Host from './OperationVerificationHost.vue'
import { requestOperationVerification } from '../utils/operationVerification'
const modal = { template: '<div v-if="open"><slot /></div>', props: ['open'] }
beforeEach(() => { vi.clearAllMocks(); api.get.mockResolvedValue({ nonce: 'test', availableMethods: ['PASSWORD'], maxAgeSeconds: 60, expiresAt: new Date(Date.now() + 120000).toISOString() }); api.delete.mockResolvedValue(undefined); api.post.mockResolvedValue({ verified: true, manualResubmitRequired: true }) })
afterEach(() => vi.restoreAllMocks())
it('verifies only the independent challenge and never replays the rejected business request', async () => {
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  await wrapper.find('input').setValue('test-secret')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(api.post).toHaveBeenCalledTimes(1)
  expect(api.post.mock.calls[0][0]).toBe('/self/security/operation-verification')
  expect(wrapper.find('input').exists()).toBe(false)
  wrapper.unmount()
})
it('does not invent a password or enrollment fallback when no acceptable factor is available', async () => {
  api.get.mockResolvedValue({ nonce: 'test', availableMethods: [], maxAgeSeconds: 60, expiresAt: new Date(Date.now() + 120000).toISOString(), unavailableReason: '没有可用因子' })
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  expect(wrapper.find('form').exists()).toBe(false); expect(api.post).not.toHaveBeenCalled(); wrapper.unmount()
})
it('ignores arbitrary and legacy error bodies', () => {
  expect(requestOperationVerification({ code: 'RECENT_TOTP_REQUIRED', action: 'access:permission:read' })).toBe(false)
  expect(requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: '*' })).toBe(false)
})

it('refreshes an expired challenge explicitly without replaying any business request', async () => {
  api.get.mockResolvedValueOnce({ nonce: 'expired', availableMethods: ['PASSWORD'], maxAgeSeconds: 60, expiresAt: new Date(Date.now() - 1).toISOString() })
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  expect(wrapper.text()).toContain('验证请求已过期')
  await wrapper.findAll('button').find(button => button.text().includes('重新获取验证请求'))!.trigger('click'); await flushPromises()
  expect(api.get).toHaveBeenCalledTimes(2); expect(api.post).not.toHaveBeenCalled(); wrapper.unmount()
})

it('waits for cancellation before fetching a replacement session challenge', async () => {
  let finish!: () => void
  api.delete.mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve }))
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  await wrapper.findAll('button').find(button => button.text().includes('重新获取验证请求'))!.trigger('click'); await flushPromises()
  expect(api.get).toHaveBeenCalledTimes(1)
  finish(); await flushPromises()
  expect(api.get).toHaveBeenCalledTimes(2); expect(api.post).not.toHaveBeenCalled(); wrapper.unmount()
})

it.each(['PASSWORD', 'TOTP'])('rejects an expired %s challenge at submission even before the next countdown tick', async method => {
  const start = Date.now(), deadline = start + 1000
  const time = vi.spyOn(Date, 'now').mockReturnValue(start)
  api.get.mockResolvedValue({ nonce: 'boundary', availableMethods: [method], maxAgeSeconds: 60, expiresAt: new Date(deadline).toISOString() })
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  await wrapper.find('input').setValue('test-secret')
  time.mockReturnValue(deadline)
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(api.post).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('验证请求已过期')
  expect((wrapper.find('input').element as HTMLInputElement).value).toBe('')
  wrapper.unmount()
})

it('clears expired proof material on server rejection and waits for explicit challenge refresh', async () => {
  api.post.mockRejectedValueOnce(new Error('验证请求已失效'))
  const wrapper = mount(Host, { global: { stubs: { 'a-modal': modal } } })
  requestOperationVerification({ code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:permission:read' }); await flushPromises()
  await wrapper.find('input').setValue('test-secret')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  expect(api.post).toHaveBeenCalledTimes(1)
  expect(api.get).toHaveBeenCalledTimes(1)
  expect(wrapper.find('input').exists()).toBe(false)
  await wrapper.findAll('button').find(button => button.text().includes('重新获取验证请求'))!.trigger('click'); await flushPromises()
  expect(api.get).toHaveBeenCalledTimes(2)
  expect(api.post).toHaveBeenCalledTimes(1)
  expect((wrapper.find('input').element as HTMLInputElement).value).toBe('')
  wrapper.unmount()
})
