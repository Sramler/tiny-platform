import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref, h, KeepAlive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ read: vi.fn() }))
const actor = ref<any>()
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: actor }) }))
vi.mock('../api/navigation', () => ({ getUiActionProjection: api.read }))
import { useUiActionProjection } from './useUiActionProjection'
let wrapper: ReturnType<typeof mount>
let projection: ReturnType<typeof useUiActionProjection>
const result = () => ({ actorId: 7, tenantId: 21, policyEpoch: 4, validUntil: new Date(Date.now() + 30000).toISOString(), items: [{ id: 1, actionKey: 'edit', title: 'Edit', conditional: true }] })
function start() { wrapper = mount(defineComponent({ setup() { projection = useUiActionProjection(ref('/system/user'), ref(true)); return () => null } })) }
beforeEach(() => { vi.useFakeTimers(); vi.clearAllMocks(); Object.defineProperty(document, 'hidden', { value: false, configurable: true }); Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }); actor.value = { id: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21, permissionsVersion: 'a' }; api.read.mockResolvedValue(result()) })
afterEach(() => { wrapper?.unmount(); vi.useRealTimers() })
it('does not poll within validity and refreshes at the real deadline', async () => {
  start(); await flushPromises(); expect(projection.visible('edit')).toBe(true)
  api.read.mockResolvedValue({ ...result(), items: [] })
  await vi.advanceTimersByTimeAsync(5000); await flushPromises(); expect(api.read).toHaveBeenCalledTimes(1)
  await vi.advanceTimersByTimeAsync(25000); await flushPromises()
  expect(projection.visible('edit')).toBe(false); expect(api.read).toHaveBeenCalledTimes(2)
})
it('does not revive a request after switching away and back', async () => {
  let resolve!: (value: unknown) => void
  api.read.mockImplementationOnce(() => new Promise(done => { resolve = done })).mockRejectedValue(new Error('denied'))
  start(); actor.value = { ...actor.value, permissionsVersion: 'b' }; actor.value = { ...actor.value, permissionsVersion: 'a' }
  await flushPromises(); resolve(result()); await flushPromises(); expect(projection.visible('edit')).toBe(false)
})
it('rejects mismatched owners and expired snapshots', async () => {
  api.read.mockResolvedValue({ ...result(), tenantId: 22 }); start(); await flushPromises(); expect(projection.visible('edit')).toBe(false)
  api.read.mockResolvedValue({ ...result(), validUntil: new Date(Date.now() - 1).toISOString() }); await projection.refresh(); expect(projection.visible('edit')).toBe(false)
})
it('preserves unexpired hints during focus revalidation, clears rejection and stops on unmount', async () => {
  start(); await flushPromises(); expect(projection.visible('edit')).toBe(true)
  api.read.mockRejectedValue(new Error('revoked')); window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } })); expect(projection.visible('edit')).toBe(true)
  await flushPromises(); expect(projection.visible('edit')).toBe(false); wrapper.unmount(); await vi.advanceTimersByTimeAsync(60000); expect(api.read).toHaveBeenCalledTimes(2)
})
it('never requests a projection for an ambiguous tenant scope', async () => {
  actor.value = { ...actor.value, activeScopeId: 22 }; start(); await flushPromises(); expect(api.read).not.toHaveBeenCalled()
})
it('clears previously visible buttons when the optional projection returns 403', async () => {
  start(); await flushPromises(); expect(projection.visible('edit')).toBe(true)
  api.read.mockRejectedValue({ response: { status: 403 } })
  await expect(projection.refresh()).resolves.toBeUndefined()
  expect(projection.visible('edit')).toBe(false)
})

it('marks a pending refresh before removing hints at their deadline', async () => {
  start(); await flushPromises()
  let complete!: (value: unknown) => void
  api.read.mockResolvedValue({ ...result(), items: [] })
  api.read.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
  window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } }))
  await vi.advanceTimersByTimeAsync(5000)
  expect(projection.visible('edit')).toBe(true)
  expect(projection.loading.value).toBe(false)
  await vi.advanceTimersByTimeAsync(25000)
  expect(projection.visible('edit')).toBe(false)
  expect(projection.loading.value).toBe(true)
  expect(api.read).toHaveBeenCalledTimes(2)

  complete({ ...result(), items: [] })
  await flushPromises()
  expect(projection.visible('edit')).toBe(false)
  expect(projection.loading.value).toBe(false)
})

it('distinguishes pending, successful empty permissions and request failure', async () => {
  let resolve!: (value: unknown) => void
  api.read.mockImplementationOnce(() => new Promise(done => { resolve = done }))
  start()
  expect(projection.loading.value).toBe(true)
  expect(projection.failed.value).toBe(false)
  resolve({ ...result(), items: [] }); await flushPromises()
  expect(projection.loading.value).toBe(false)
  expect(projection.failed.value).toBe(false)
  api.read.mockRejectedValue(new Error('network'))
  await projection.refresh()
  expect(projection.loading.value).toBe(false)
  expect(projection.failed.value).toBe(true)
})

it('pauses hidden pages and coalesces changes until visible again', async () => {
  start(); await flushPromises()
  Object.defineProperty(document, 'hidden', { value: true, configurable: true })
  window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } }))
  await vi.advanceTimersByTimeAsync(30000); expect(api.read).toHaveBeenCalledTimes(1)
  expect(projection.visible('edit')).toBe(false)
  api.read.mockResolvedValue(result())
  Object.defineProperty(document, 'hidden', { value: false, configurable: true })
  document.dispatchEvent(new Event('visibilitychange')); window.dispatchEvent(new Event('focus'))
  await flushPromises(); expect(api.read).toHaveBeenCalledTimes(2)
  expect(projection.visible('edit')).toBe(true)
})
it('ignores ordinary rechecks and revalidates once on focus', async () => {
  start(); await flushPromises()
  window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: false } }))
  await flushPromises(); expect(api.read).toHaveBeenCalledTimes(1)
  window.dispatchEvent(new Event('focus')); await flushPromises(); expect(api.read).toHaveBeenCalledTimes(2)
})

it('suspends cached pages and reloads their projection when activated again', async () => {
  const showing = ref(true)
  const Page = defineComponent({ setup() { projection = useUiActionProjection(ref('/system/user'), ref(true)); return () => null } })
  wrapper = mount(defineComponent({ setup: () => () => h('div', [
    h('button', { onClick: () => { showing.value = !showing.value } }, 'switch page'),
    h(KeepAlive, null, { default: () => showing.value ? h(Page) : null }),
  ]) }))
  await flushPromises(); expect(api.read).toHaveBeenCalledTimes(1)
  await wrapper.get('button').trigger('click'); await flushPromises()
  window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } }))
  await vi.advanceTimersByTimeAsync(60000); expect(api.read).toHaveBeenCalledTimes(1)
  expect(projection.visible('edit')).toBe(false)
  api.read.mockResolvedValue(result())
  await wrapper.get('button').trigger('click'); await flushPromises()
  expect(api.read).toHaveBeenCalledTimes(2); expect(projection.visible('edit')).toBe(true)
})
it('coalesces concurrent change notifications into one follow-up read', async () => {
  start(); await flushPromises()
  let complete!: (value: unknown) => void
  api.read.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
  const changed = () => window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } }))
  changed(); changed(); changed(); expect(api.read).toHaveBeenCalledTimes(2)
  complete(result()); await flushPromises(); expect(api.read).toHaveBeenCalledTimes(3)
})
