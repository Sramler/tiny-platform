import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import { afterEach, describe, expect, it, vi } from 'vitest'

const script = readFileSync(`${process.cwd()}/public/preboot.js`, 'utf8')
function boot() {
  const text = { textContent: '正在准备启动资源，请稍候...', className: '' }
  const retry = { hidden: true, addEventListener: vi.fn() }
  const listeners = new Map<string, (event?: unknown) => void>()
  const window = {
    __TINY_APP_MOUNTED__: false,
    setTimeout, clearTimeout,
    location: { reload: vi.fn() },
    addEventListener: (name: string, handler: (event?: unknown) => void) => listeners.set(name, handler),
  }
  runInNewContext(script, { window, document: { getElementById: (id: string) => id === 'app-preboot-text' ? text : retry } })
  return { text, retry, window, listeners }
}
afterEach(() => vi.useRealTimers())
describe('startup recovery', () => {
  it('offers recovery immediately after dependency failure and retains the error after timeout', () => {
    vi.useFakeTimers()
    const state = boot()
    state.listeners.get('tiny:startup-error')!()
    expect(state.text.textContent).toContain('应用启动失败')
    expect(state.retry.hidden).toBe(false)
    vi.advanceTimersByTime(20000)
    expect(state.text.textContent).toContain('应用启动失败')
    state.retry.addEventListener.mock.calls[0]![1]()
    expect(state.window.location.reload).toHaveBeenCalledOnce()
  })
  it('offers recovery when the startup entry itself fails', () => {
    vi.useFakeTimers()
    const state = boot()
    state.listeners.get('error')!({ target: { id: 'app-startup' } })
    expect(state.text.textContent).toContain('应用启动失败')
  })
  it('handles a production module entry without the source script id', () => {
    vi.useFakeTimers()
    const state = boot()
    state.listeners.get('error')!({ target: { tagName: 'SCRIPT', type: 'module' } })
    expect(state.text.textContent).toContain('应用启动失败')
    expect(state.retry.hidden).toBe(false)
  })
  it('bounds waiting when requests never complete', () => {
    vi.useFakeTimers()
    const state = boot()
    vi.advanceTimersByTime(15000)
    expect(state.text.textContent).toContain('应用启动超时')
    expect(state.retry.hidden).toBe(false)
  })
  it('does not treat unrelated resource failures or mounted application errors as startup failures', () => {
    vi.useFakeTimers()
    const state = boot()
    state.listeners.get('error')!({ target: { id: 'some-image' } })
    expect(state.retry.hidden).toBe(true)
    state.window.__TINY_APP_MOUNTED__ = true
    state.listeners.get('tiny:startup-error')!()
    vi.advanceTimersByTime(15000)
    expect(state.retry.hidden).toBe(true)
    expect(state.text.textContent).toContain('正在准备')
  })
})
