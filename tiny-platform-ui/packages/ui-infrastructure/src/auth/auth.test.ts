import { beforeEach, describe, expect, it, vi } from 'vitest'
import { refreshSessionPrincipal, resetSessionPrincipal, invalidateSessionAuthorization, ensureAuthInitialized, useAuth } from './auth'

vi.mock('@tiny-platform/ui-infrastructure/utils/csrf', () => ({
  ensureCsrfToken: vi.fn().mockResolvedValue({ headerName: 'X-CSRF-TOKEN', token: 'csrf' }),
  isUnsafeHttpMethod: (method?: string) => !['GET', 'HEAD', 'OPTIONS'].includes((method || 'GET').toUpperCase()),
}))

describe('Web Session auth', () => {
  beforeEach(() => {
    useAuth().user.value = null
    vi.stubGlobal('fetch', vi.fn())
  })

  it('clears advisory permissions after failed revalidation without losing session identity', () => {
    useAuth().user.value = { userId: 7, activeScopeType: 'PLATFORM', permissionsVersion: '1',
      authenticationMethods: ['password'], authorities: ['platform:policy:approve'], roles: ['reviewer'] }
    invalidateSessionAuthorization()
    expect(useAuth().user.value).toMatchObject({ userId: 7, activeScopeType: 'PLATFORM', permissionsVersion: null,
      authenticationMethods: ['password'], authorities: [], roles: [] })
  })

  it('an aborted authority read cannot restore its late response', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const controller = new AbortController()
    const pending = refreshSessionPrincipal({ signal: controller.signal })
    controller.abort(); invalidateSessionAuthorization()
    finish(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'stale' })))
    await pending
    expect(useAuth().user.value).toBeNull()
  })

  it('loads the current principal from the HttpOnly Session', async () => {
    vi.mocked(fetch).mockResolvedValue(new Response(JSON.stringify({
      userId: 7,
      username: 'admin',
      authorities: ['system:user:list'],
      authenticationMethods: ['password'],
      activeScopeType: 'PLATFORM',
    }), { status: 200, headers: { 'Content-Type': 'application/json' } }))

    await expect(refreshSessionPrincipal()).resolves.toMatchObject({ username: 'admin', authorities: ['system:user:list'], authenticationMethods: ['password'] })
    expect(vi.mocked(fetch)).toHaveBeenCalledWith(expect.stringContaining('/sys/users/current'), {
      method: 'GET',
      credentials: 'include',
      headers: { Accept: 'application/json' },
    })
    expect(useAuth().isAuthenticated.value).toBe(true)
  })

  it('clears the principal when the Session is unauthorized', async () => {
    useAuth().user.value = { userId: 7 }
    vi.mocked(fetch).mockResolvedValue(new Response(null, { status: 401 }))
    await expect(refreshSessionPrincipal()).resolves.toBeNull()
    expect(useAuth().user.value).toBeNull()
  })

  it('does not restore an older scope or permission version after a newer refresh', async () => {
    let finishOld!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>((resolve) => { finishOld = resolve }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ userId: 7, activeTenantId: 2, permissionsVersion: 'new' })))
    const old = refreshSessionPrincipal()
    await refreshSessionPrincipal()
    finishOld(new Response(JSON.stringify({ userId: 7, activeTenantId: 1, permissionsVersion: 'old' })))
    await expect(old).resolves.toMatchObject({ activeTenantId: 2, permissionsVersion: 'new' })
    expect(useAuth().user.value).toMatchObject({ activeTenantId: 2, permissionsVersion: 'new' })
  })

  it('does not resurrect a principal after a newer unauthorized response', async () => {
    let finishOld!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>((resolve) => { finishOld = resolve }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
    const old = refreshSessionPrincipal()
    await refreshSessionPrincipal()
    finishOld(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'old' })))
    await expect(old).resolves.toBeNull()
    expect(useAuth().user.value).toBeNull()
  })

  it('invalidates an in-flight principal refresh even when logout fails', async () => {
    useAuth().user.value = { userId: 7 }
    let finishOld!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>((resolve) => { finishOld = resolve }))
      .mockResolvedValueOnce(new Response(null, { status: 500 }))
    const old = refreshSessionPrincipal()
    const logout = useAuth().logout()
    expect(useAuth().user.value).toBeNull()
    await expect(logout).rejects.toThrow('logout failed')
    finishOld(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'old' })))
    await expect(old).resolves.toBeNull()
    expect(useAuth().user.value).toBeNull()
  })

  it('a runtime reset invalidates pending reads and permits a new bootstrap', async () => {
    let finishOld!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>((resolve) => { finishOld = resolve }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ userId: 8, permissionsVersion: 'new-session' })))
    const old = refreshSessionPrincipal()
    resetSessionPrincipal()
    await ensureAuthInitialized()
    finishOld(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'old-session' })))
    await old
    expect(useAuth().user.value).toMatchObject({ userId: 8, permissionsVersion: 'new-session' })
  })

  it('rechecks freshness after slow JSON parsing and ignores stale transport failures', async () => {
    let parseOld!: (value: unknown) => void
    vi.mocked(fetch).mockResolvedValueOnce({ ok: true, status: 200,
      json: () => new Promise((resolve) => { parseOld = resolve }),
    } as Response)
      .mockResolvedValueOnce(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'new' })))
    const old = refreshSessionPrincipal()
    await Promise.resolve()
    await refreshSessionPrincipal()
    parseOld({ userId: 7, permissionsVersion: 'old' })
    await expect(old).resolves.toMatchObject({ permissionsVersion: 'new' })

    let failOld!: (reason: Error) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise<Response>((_, reject) => { failOld = reject }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ userId: 7, permissionsVersion: 'latest' })))
    const failing = refreshSessionPrincipal()
    await refreshSessionPrincipal()
    failOld(new Error('old request failed'))
    await expect(failing).resolves.toMatchObject({ permissionsVersion: 'latest' })
  })

  it('never forwards Authorization and attaches CSRF to unsafe requests', async () => {
    vi.mocked(fetch).mockResolvedValue(new Response(null, { status: 204 }))
    await useAuth().fetchWithAuth('/sys/example', {
      method: 'POST',
      headers: { Authorization: 'Bearer must-not-leak' },
    })
    const init = vi.mocked(fetch).mock.calls[0]?.[1]
    const headers = new Headers(init?.headers)
    expect(headers.has('Authorization')).toBe(false)
    expect(headers.get('X-CSRF-TOKEN')).toBe('csrf')
    expect(init?.credentials).toBe('include')
  })

  it('uses the caller signal across the ordinary eight-second deadline and forwards its cancellation', async () => {
    vi.useFakeTimers()
    try {
      vi.mocked(fetch).mockImplementation((_url, init) => new Promise<Response>((_, reject) => {
        const signal = init!.signal!
        signal.addEventListener('abort', () => reject(signal.reason), { once: true })
      }))
      const caller = new AbortController()
      const { fetchWithAuth } = useAuth()
      const custom = fetchWithAuth('/sys/menus/tree', { signal: caller.signal })
      const ordinary = expect(fetchWithAuth('/sys/example')).rejects.toMatchObject({ name: 'AbortError' })
      expect(vi.mocked(fetch).mock.calls[0]?.[1]?.signal).toBe(caller.signal)
      await vi.advanceTimersByTimeAsync(8_001)
      await ordinary
      expect(caller.signal.aborted).toBe(false)
      const reason = new Error('Caller canceled')
      caller.abort(reason)
      await expect(custom).rejects.toBe(reason)
    } finally {
      vi.useRealTimers()
    }
  })
})
