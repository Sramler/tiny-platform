import { afterEach, expect, it, vi } from 'vitest'
import { startAuthorizationEvents } from './authorizationEvents'
import { startAuthorizationRevalidation } from './authorizationRevalidation'

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers() })
it('does not race bootstrap principal and menu reads', () => {
  class Stream extends EventTarget { static instance: Stream; close = vi.fn(); constructor() { super(); Stream.instance = this } }
  vi.stubGlobal('EventSource', Stream)
  const hint=vi.fn();window.addEventListener('tiny-platform:authorization-recheck',hint)
  let ready=false;const stop=startAuthorizationEvents(()=>ready)
  try {
    Stream.instance.dispatchEvent(new Event('recheck'));expect(hint).not.toHaveBeenCalled()
    ready=true;Stream.instance.dispatchEvent(new Event('recheck'));expect(hint).toHaveBeenCalledOnce()
  } finally {stop();window.removeEventListener('tiny-platform:authorization-recheck',hint)}
})
it('treats SSE as a recheck hint and closes the stream on disposal', async () => {
  class Stream extends EventTarget { static instance: Stream; close = vi.fn(); constructor(public url: string) { super(); Stream.instance = this } }
  vi.stubGlobal('EventSource', Stream)
  Object.defineProperty(document, 'hidden', { value: false, configurable: true })
  const refresh = vi.fn(async () => {}); const changed = vi.fn()
  const stopCheck = startAuthorizationRevalidation({ snapshot: () => 'same', refresh, changed, unavailable: vi.fn() })
  const stop = startAuthorizationEvents()
  try {
    expect(Stream.instance.url).toBe('/self/authorization/events')
    Stream.instance.dispatchEvent(new MessageEvent('recheck', { data: '{"allow":true}' }))
    await vi.waitFor(() => expect(changed).toHaveBeenCalledOnce())
    expect(refresh).toHaveBeenCalledOnce()
    stop(); expect(Stream.instance.close).toHaveBeenCalledOnce()
    Stream.instance.dispatchEvent(new Event('recheck'))
    expect(refresh).toHaveBeenCalledOnce()
  } finally { stopCheck(); stop() }
})
it('does not lose a notification received during an in-flight authority read', async () => {
  vi.useFakeTimers()
  Object.defineProperty(document, 'hidden', { value: false, configurable: true })
  let resolve!: () => void
  const refresh = vi.fn().mockImplementationOnce(() => new Promise<void>(r => { resolve = r })).mockResolvedValue(undefined)
  const changed = vi.fn()
  const stop = startAuthorizationRevalidation({ snapshot: () => 'same', refresh, changed, unavailable: vi.fn() })
  try {
    window.dispatchEvent(new Event('focus'))
    window.dispatchEvent(new CustomEvent('tiny-platform:authorization-recheck', { detail: { projections: true } }))
    resolve(); await vi.advanceTimersByTimeAsync(0)
    expect(refresh).toHaveBeenCalledTimes(2); expect(changed).toHaveBeenCalledOnce()
  } finally { stop() }
})
