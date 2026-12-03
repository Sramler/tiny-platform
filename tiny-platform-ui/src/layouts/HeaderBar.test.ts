/**
 * HeaderBar：作用域切换编排单测（`confirmSwitchScope`）。
 * - Web 作用域切换后重读 Session principal，不存在浏览器 token renew。
 */
import { mount, flushPromises } from '@vue/test-utils'
import { ref, type Ref } from 'vue'
import type { SessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  logout: vi.fn(),
  fetchWithAuth: vi.fn(),
  fetchCorrelated: vi.fn(),
  refreshSessionPrincipal: vi.fn(),
  switchActiveScope: vi.fn(),
  reauthenticateTargetScope: vi.fn(),
  getCurrentUser: vi.fn(),
  notifyActiveScopeChanged: vi.fn(),
  getOrgList: vi.fn(),
  getActiveTenantId: vi.fn(),
  setActiveTenantId: vi.fn(),
  clearActiveTenantId: vi.fn(),
  clearTenantCode: vi.fn(),
  setLoginMode: vi.fn(),
}))

const messageMocks = vi.hoisted(() => ({
  success: vi.fn(),
  warning: vi.fn(),
  error: vi.fn(),
  info: vi.fn(),
  loading: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: sessionUser,
    logout: mocks.logout,
    fetchWithAuth: mocks.fetchWithAuth,
    refreshSessionPrincipal: mocks.refreshSessionPrincipal,
  }),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/correlationId', () => ({ fetchWithCorrelationId: mocks.fetchCorrelated }))

vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  reauthenticateTargetScope: mocks.reauthenticateTargetScope,
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  getCurrentUser: mocks.getCurrentUser,
  switchActiveScope: mocks.switchActiveScope,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/activeScopeEvents', () => ({
  notifyActiveScopeChanged: mocks.notifyActiveScopeChanged,
  ACTIVE_SCOPE_CHANGED_EVENT: 'active-scope-changed',
}))

vi.mock('@tiny-platform/tenant-ui/api/org', () => ({
  getOrgList: mocks.getOrgList,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({
  getActiveTenantId: mocks.getActiveTenantId,
  setActiveTenantId: mocks.setActiveTenantId,
  clearActiveTenantId: mocks.clearActiveTenantId,
  clearTenantCode: mocks.clearTenantCode,
  setLoginMode: mocks.setLoginMode,
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
}))

vi.mock('ant-design-vue', async (importOriginal) => {
  const mod = await importOriginal<typeof import('ant-design-vue')>()
  return {
    ...mod,
    message: messageMocks,
  }
})

import HeaderBar from '@/layouts/HeaderBar.vue'

let sessionUser: Ref<SessionPrincipal | null>
const currentUserPayload: SessionPrincipal = {
  id: '1',
  username: 'alice',
  nickname: 'Alice',
  activeScopeType: 'TENANT',
  activeTenantId: '7',
  permissionsVersion: 'epoch-1',
  hasAvatar: false,
}

async function mountHeaderBar() {
  const wrapper = mount(HeaderBar, {
    global: {
      stubs: {
        UserOutlined: true,
        SettingOutlined: true,
        LogoutOutlined: true,
        DownOutlined: true,
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('HeaderBar.vue confirmSwitchScope', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    URL.revokeObjectURL = vi.fn()
    URL.createObjectURL = vi.fn(() => 'blob:avatar')
    sessionUser = ref({ ...currentUserPayload })
    mocks.fetchCorrelated.mockResolvedValue({ status: 204, headers: new Headers({ 'X-Avatar-Scope': 'TENANT:7', 'X-Avatar-User-Id': '1', 'X-Avatar-Revision': '0', 'X-Avatar-Profile-Revision': '1' }) })
    mocks.getOrgList.mockResolvedValue([])
    mocks.switchActiveScope.mockResolvedValue({ success: true, tokenRefreshRequired: false })
    mocks.refreshSessionPrincipal.mockResolvedValue(currentUserPayload)
    mocks.getActiveTenantId.mockReturnValue('7')
  })

  it('requires actual target password after realm rejection without sending factor evidence', async () => {
    mocks.switchActiveScope.mockRejectedValueOnce({ response: { status: 409,
      data: { code: 'TARGET_REAUTHENTICATION_REQUIRED' } } })
    mocks.reauthenticateTargetScope.mockResolvedValue({ success: true, activeScopeType: 'TENANT', activeTenantId: 7 })
    const wrapper = await mountHeaderBar()
    await wrapper.vm.confirmSwitchScope()
    expect(wrapper.vm.targetReauthenticationRequired).toBe(true)
    expect(mocks.refreshSessionPrincipal).not.toHaveBeenCalled()
    wrapper.vm.targetPassword = 'target-password'
    await wrapper.vm.confirmSwitchScope()
    expect(mocks.reauthenticateTargetScope).toHaveBeenCalledWith({ scopeType: 'TENANT', scopeId: '7', password: 'target-password' })
    expect(wrapper.vm.targetPassword).toBe('')
    expect(mocks.refreshSessionPrincipal).toHaveBeenCalledTimes(1)
  })

  it('keeps the active tenant after an unavailable target and clears a challenge when the target changes', async () => {
    const wrapper = await mountHeaderBar()
    wrapper.vm.nextScopeId = '8'
    mocks.switchActiveScope.mockRejectedValueOnce({ response: { status: 409, data: { code: 'TARGET_REAUTHENTICATION_REQUIRED' } } })
    await wrapper.vm.confirmSwitchScope()
    expect(wrapper.vm.targetReauthenticationRequired).toBe(true)
    wrapper.vm.targetPassword = 'only-for-8'
    wrapper.vm.nextScopeId = '9'
    expect(wrapper.vm.targetReauthenticationRequired).toBe(false)
    expect(wrapper.vm.targetPassword).toBe('')
    mocks.switchActiveScope.mockRejectedValueOnce({ response: { status: 403, data: { code: 'TARGET_SCOPE_UNAVAILABLE' } } })
    await wrapper.vm.confirmSwitchScope()
    expect(wrapper.vm.scopeSwitchError).toContain('无法进入目标租户')
    expect(mocks.reauthenticateTargetScope).not.toHaveBeenCalled()
    expect(mocks.setActiveTenantId).not.toHaveBeenCalled()
    expect(mocks.refreshSessionPrincipal).not.toHaveBeenCalled()
    expect(mocks.notifyActiveScopeChanged).not.toHaveBeenCalled()
  })

  it('preserves the target challenge after a wrong password and clears only the attempt', async () => {
    const wrapper = await mountHeaderBar()
    mocks.switchActiveScope.mockRejectedValueOnce({ response: { status: 409, data: { code: 'TARGET_REAUTHENTICATION_REQUIRED' } } })
    await wrapper.vm.confirmSwitchScope()
    wrapper.vm.targetPassword = 'incorrect'
    mocks.reauthenticateTargetScope.mockRejectedValueOnce({ response: { status: 403, data: { code: 'TARGET_VERIFICATION_FAILED' } } })
    await wrapper.vm.confirmSwitchScope()
    expect(wrapper.vm.targetReauthenticationRequired).toBe(true)
    expect(wrapper.vm.targetPassword).toBe('')
    expect(wrapper.vm.scopeSwitchError).toContain('验证未通过')
    expect(mocks.refreshSessionPrincipal).not.toHaveBeenCalled()
  })

  it('ignores a late challenge after leaving the target and does not submit twice', async () => {
    const wrapper = await mountHeaderBar()
    let rejectSwitch!: (error: unknown) => void
    mocks.switchActiveScope.mockReturnValueOnce(new Promise((_, reject) => { rejectSwitch = reject }))
    const pending = wrapper.vm.confirmSwitchScope()
    await wrapper.vm.confirmSwitchScope()
    expect(mocks.switchActiveScope).toHaveBeenCalledTimes(1)
    wrapper.vm.nextScopeId = '8'
    wrapper.vm.nextScopeId = '7'
    rejectSwitch({ response: { status: 409, data: { code: 'TARGET_REAUTHENTICATION_REQUIRED' } } })
    await pending
    expect(wrapper.vm.targetReauthenticationRequired).toBe(false)
  })

  it('when bearerAuthorizationRequired is false, refreshes the Session profile and broadcasts', async () => {
    mocks.switchActiveScope.mockResolvedValue({ success: true, bearerAuthorizationRequired: false })

    const wrapper = await mountHeaderBar()

    await wrapper.vm.confirmSwitchScope()
    await flushPromises()

    expect(mocks.refreshSessionPrincipal).toHaveBeenCalledTimes(1)
    expect(mocks.switchActiveScope).toHaveBeenCalledWith({
      scopeType: 'TENANT',
      scopeId: '7',
    })
    expect(mocks.getCurrentUser).not.toHaveBeenCalled()
    expect(messageMocks.success).toHaveBeenCalledWith('作用域已切换')
    expect(messageMocks.warning).not.toHaveBeenCalled()
    expect(mocks.notifyActiveScopeChanged).toHaveBeenCalledTimes(1)
  })

  it('ignores legacy token flags and rereads the Session once after switching', async () => {
    const order: string[] = []
    mocks.switchActiveScope.mockImplementation(async () => {
      order.push('switch')
      return { success: true, tokenRefreshRequired: true, newActiveScopeType: 'TENANT' }
    })
    mocks.refreshSessionPrincipal.mockImplementation(async () => {
      order.push('session')
      return currentUserPayload
    })

    const wrapper = await mountHeaderBar()

    await wrapper.vm.confirmSwitchScope()
    await flushPromises()

    expect(order).toEqual(['switch', 'session'])
    expect(mocks.getCurrentUser).not.toHaveBeenCalled()
    expect(messageMocks.success).toHaveBeenCalledWith('作用域已切换')
    expect(messageMocks.warning).not.toHaveBeenCalled()
    expect(mocks.notifyActiveScopeChanged).toHaveBeenCalledTimes(1)
  })

  it('returns to session bootstrap when the switched identity cannot be reloaded', async () => {
    mocks.switchActiveScope.mockResolvedValue({ success: true, tokenRefreshRequired: true })
    mocks.refreshSessionPrincipal.mockRejectedValue(new Error('session refresh failed'))

    const wrapper = await mountHeaderBar()

    const replace = vi.fn()
    vi.stubGlobal('location', { ...window.location, replace })
    try { await wrapper.vm.confirmSwitchScope() } finally { vi.unstubAllGlobals() }
    await flushPromises()

    expect(mocks.refreshSessionPrincipal).toHaveBeenCalledTimes(1)
    expect(mocks.getCurrentUser).not.toHaveBeenCalled()
    expect(replace).toHaveBeenCalledWith('/bootstrap?redirect=%2F')
    expect(messageMocks.success).not.toHaveBeenCalled()
    expect(mocks.notifyActiveScopeChanged).not.toHaveBeenCalled()
  })

  it('when activeScopeType is PLATFORM and local activeTenantId missing: blocks scope switch', async () => {
    mocks.getActiveTenantId.mockReturnValue(null)
    sessionUser.value = {
      ...currentUserPayload,
      activeScopeType: 'PLATFORM',
      activeTenantId: undefined,
    }

    const wrapper = await mountHeaderBar()
    mocks.switchActiveScope.mockClear()

    await wrapper.vm.confirmSwitchScope()
    await flushPromises()

    expect(mocks.switchActiveScope).not.toHaveBeenCalled()
    expect(messageMocks.warning).toHaveBeenCalledWith('当前平台态不支持在此处切换作用域')
  })

  it('syncs local platform context before refreshing the Session principal', async () => {
    const order: string[] = []
    mocks.switchActiveScope.mockImplementation(async () => {
      order.push('switch')
      return { success: true, tokenRefreshRequired: true, newActiveScopeType: 'PLATFORM' }
    })
    mocks.setLoginMode.mockImplementation(() => {
      order.push('loginMode')
    })
    mocks.clearTenantCode.mockImplementation(() => {
      order.push('clearTenantCode')
    })
    mocks.clearActiveTenantId.mockImplementation(() => {
      order.push('clearActiveTenantId')
    })
    mocks.refreshSessionPrincipal.mockImplementation(async () => {
      order.push('session')
      sessionUser.value = { ...currentUserPayload, activeScopeType: 'PLATFORM', activeTenantId: undefined }
      return sessionUser.value
    })

    const wrapper = await mountHeaderBar()
    ;(wrapper.vm as any).nextScopeType = 'PLATFORM'

    await wrapper.vm.confirmSwitchScope()
    await flushPromises()

    expect(mocks.switchActiveScope).toHaveBeenCalledWith({
      scopeType: 'PLATFORM',
      scopeId: null,
    })
    expect(order).toEqual([
      'switch',
      'loginMode',
      'clearTenantCode',
      'clearActiveTenantId',
      'session',
    ])
    expect(wrapper.text()).toContain('PLATFORM')
    expect(messageMocks.success).toHaveBeenCalledWith('作用域已切换')
  })

  it('shows a neutral skeleton before current user resolves to avoid TENANT/PLATFORM flicker', async () => {
    sessionUser.value = null

    const wrapper = mount(HeaderBar, {
      global: {
        stubs: {
          UserOutlined: true,
          SettingOutlined: true,
          LogoutOutlined: true,
          DownOutlined: true,
        },
      },
    })

    expect(wrapper.text()).toContain('用户信息加载中')
    expect(wrapper.text()).not.toContain('管理员')
    expect(wrapper.text()).not.toContain('TENANT')

    sessionUser.value = currentUserPayload
    await flushPromises()

    expect(wrapper.text()).toContain('Alice')
    expect(wrapper.text()).toContain('TENANT')
    expect(mocks.getCurrentUser).not.toHaveBeenCalled()
    sessionUser.value = null
    await flushPromises()
    expect(wrapper.text()).not.toContain('Alice')
    expect(wrapper.text()).not.toContain('TENANT')
    wrapper.unmount()
  })

  it('uses the default avatar without a second request when the Session reports absence', async () => {
    const wrapper = await mountHeaderBar()
    expect(wrapper.find('img.avatar').exists()).toBe(false)
    expect(mocks.fetchCorrelated).not.toHaveBeenCalled()
    expect(URL.createObjectURL).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('loads avatar through authenticated blob fetch when current user has avatar', async () => {
    const blob = new Blob(['avatar'], { type: 'image/png' })
    sessionUser.value = { ...currentUserPayload, hasAvatar: true }
    mocks.fetchCorrelated.mockResolvedValue({
      ok: true,
      status: 200,
      headers: new Headers({ 'content-type': 'image/png', 'X-Avatar-Scope': 'TENANT:7', 'X-Avatar-User-Id': '1', 'X-Avatar-Revision': '1', 'X-Avatar-Profile-Revision': '1' }),
      blob: vi.fn().mockResolvedValue(blob),
    })

    const wrapper = await mountHeaderBar()
    await flushPromises()

    expect(mocks.fetchCorrelated).toHaveBeenCalledWith(
      expect.stringContaining('/sys/users/current/avatar'),
      expect.objectContaining({
        credentials: 'include',
        cache: 'no-store',
      }),
    )
    expect(URL.createObjectURL).toHaveBeenCalledWith(blob)
    expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:avatar')
    sessionUser.value = { ...sessionUser.value, nickname: '新显示名' }
    await flushPromises()
    expect(wrapper.text()).toContain('新显示名')
    expect(mocks.fetchCorrelated).toHaveBeenCalledTimes(1)
    sessionUser.value = { ...currentUserPayload, activeTenantId: '8' }
    await flushPromises()
    expect(wrapper.find('img.avatar').exists()).toBe(false)
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:avatar')
    wrapper.unmount()
  })
})
