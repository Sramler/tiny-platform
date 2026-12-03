import { describe, it, expect, vi, beforeEach } from 'vitest'
const state = vi.hoisted(() => ({ refresh: vi.fn(), authenticated: { value: false } }))
vi.mock('./auth', () => ({ refreshSessionPrincipal: state.refresh, useAuth: () => ({ isAuthenticated: state.authenticated }) }))
import { restoreAuthState } from './authBootstrap'
describe('current session recovery', () => {
  beforeEach(() => { state.refresh.mockReset(); state.authenticated.value = false })
  it('does not classify connection failure as missing login', async () => {
    state.refresh.mockRejectedValue(new Error('unavailable'))
    expect((await restoreAuthState()).status).toBe('error')
    expect((await restoreAuthState()).status).toBe('error')
    expect(state.refresh).toHaveBeenCalledTimes(2)
  })
  it('uses fresh server result after recovery', async () => {
    state.refresh.mockResolvedValue(null)
    expect((await restoreAuthState()).status).toBe('login_required')
    state.refresh.mockImplementation(async () => { state.authenticated.value = true })
    expect((await restoreAuthState()).status).toBe('authenticated')
  })
})
