import { describe, expect, it, vi } from 'vitest'
import { workspaceSourceCache } from '../config/workspaceSourceCache'

describe('workspace source HTTP cache', () => {
  it.each([
    ['/node_modules/@tiny-platform/scheduling-ui/src/index.ts?v=old', 'no-cache'],
    ['/node_modules/@tiny-platform/runtime-ui/src/pages/Page.vue', 'no-cache'],
    ['/node_modules/.vite/deps/vue.js?v=hash', 'max-age=31536000,immutable'],
    ['/other/path.ts', 'max-age=31536000,immutable'],
  ])('sets the correct policy for %s', (url, expected) => {
    let middleware: any
    const plugin = workspaceSourceCache()
    ;(plugin.configureServer as Function)({ middlewares: { use: (fn: any) => { middleware = fn } } })
    const headers = new Map()
    const response = { setHeader(name: string, value: unknown) { headers.set(name.toLowerCase(), value); return this } }
    const next = vi.fn()
    middleware({ url }, response, next)
    response.setHeader('Cache-Control', 'max-age=31536000,immutable')
    response.setHeader('Content-Type', 'text/javascript')
    expect(headers.get('cache-control')).toBe(expected)
    expect(headers.get('content-type')).toBe('text/javascript')
    expect(next).toHaveBeenCalledOnce()
  })
})
