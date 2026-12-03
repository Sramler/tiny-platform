import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('ant-design-vue', () => ({
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  Modal: { confirm: vi.fn() },
}))

const userApiMocks = vi.hoisted(() => ({
  getCurrentUser: vi.fn(),
}))

const identityMocks = vi.hoisted(() => ({
  readSelfTotp: vi.fn(), revokeSelfTotp: vi.fn(), readSelfProfile: vi.fn(), readSelfCredential: vi.fn(), writeSelfProfile: vi.fn(), changeSelfPassword: vi.fn(),
  principal: { id: '1', activeScopeType: 'TENANT', activeTenantId: '9', permissionsVersion: 'epoch-1' },
  reset: vi.fn(),
}))
const authPrincipal = ref({ ...identityMocks.principal })
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({ user: authPrincipal }), resetSessionPrincipal: identityMocks.reset,
}))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  readSelfTotp: identityMocks.readSelfTotp, revokeSelfTotp: identityMocks.revokeSelfTotp,
  readSelfProfile: identityMocks.readSelfProfile, readSelfCredential: identityMocks.readSelfCredential,
  writeSelfProfile: identityMocks.writeSelfProfile, changeSelfPassword: identityMocks.changeSelfPassword,
}))

const securityApiMocks = vi.hoisted(() => ({
  getSecurityStatus: vi.fn(),
  getSecuritySessions: vi.fn(),
  revokeSecuritySession: vi.fn(),
  revokeOtherSecuritySessions: vi.fn(),
}))

const routerMocks = vi.hoisted(() => ({
  routeQuery: {} as Record<string, unknown>,
  routerPush: vi.fn(),
}))

const tenantContextMocks = vi.hoisted(() => ({
  getActiveTenantId: vi.fn(),
}))

vi.mock('@tiny-platform/identity-ui/api/security', () => ({
  getSecurityStatus: securityApiMocks.getSecurityStatus,
  getSecuritySessions: securityApiMocks.getSecuritySessions,
  revokeSecuritySession: securityApiMocks.revokeSecuritySession,
  revokeOtherSecuritySessions: securityApiMocks.revokeOtherSecuritySessions,
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  getCurrentUser: userApiMocks.getCurrentUser,
  updateUser: vi.fn(),
}))

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return {
    ...actual,
    useRouter: () => ({ push: routerMocks.routerPush, replace: routerMocks.routerPush }),
    useRoute: () => ({ path: '/profile/setting', query: routerMocks.routeQuery, meta: {} }),
  }
})

vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@tiny-platform/ui-infrastructure/utils/tenant')>()
  return {
    ...actual,
    getActiveTenantId: tenantContextMocks.getActiveTenantId,
  }
})

const CardStub = defineComponent({
  props: { title: { type: String, default: '' } },
  template: `<div><div class="card-title">{{ title }}</div><slot /></div>`,
})

const ModalStub = defineComponent({
  props: { open: Boolean }, emits: ['ok'],
  template: '<div v-if="open"><slot /><button data-test="revoke-confirm" @click="$emit(\'ok\')">确认撤销</button></div>',
})
const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\')"><slot /></button>',
})

const mountedWrappers: Array<{ unmount: () => void }> = []
afterEach(() => { for (const wrapper of mountedWrappers.splice(0)) wrapper.unmount() })
function mountSetting() {
  const wrapper = mount(Setting, {
    global: {
      stubs: {
        'a-card': CardStub,
        'a-tabs': { emits: ['update:activeKey'], template: `<div><button data-test="password-tab" @click="$emit('update:activeKey', 'password')">修改密码</button><slot /></div>` },
        'a-tab-pane': PassThrough,
        'a-form': { emits: ['finish'], template: `<form @submit.prevent="$emit('finish')"><slot /></form>` },
        'a-form-item': PassThrough,
        'a-input': PassThrough,
        'a-input-password': { props: ['value'], emits: ['update:value'], template: `<input type="password" :value="value" @input="$emit('update:value', $event.target.value)" />` },
        'a-button': ButtonStub,
        'a-upload': PassThrough,
        'a-avatar': PassThrough,
        'a-space': PassThrough,
        'a-spin': PassThrough,
        'a-alert': { props: ['message'], template: '<p>{{ message }}</p>' },
        'a-modal': ModalStub,
        'a-empty': PassThrough,
        'a-tag': PassThrough,
        UserOutlined: PassThrough,
      },
    },
  })
  mountedWrappers.push(wrapper)
  return wrapper
}

import Setting from '@tiny-platform/identity-ui/pages/Setting.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

function totpView(state: string, enrollmentState: string) {
  return { subjectId: '1', scopeType: 'TENANT', tenantId: '9', permissionsVersion: 'epoch-1',
    credential: { userId: '1', credentialId: state === 'ABSENT' ? null : '4', generation: state === 'ABSENT' ? '0' : '1', realmKey: 'GLOBAL', state, sharedAcrossScopes: true },
    enrollment: { enrollmentId: enrollmentState === 'ABSENT' ? null : '123e4567-e89b-42d3-a456-426614174000', revision: enrollmentState === 'ABSENT' ? '0' : '1', state: enrollmentState,
      expiresAt: enrollmentState === 'ABSENT' ? null : '2030-01-01T00:00:00Z', baseCredentialId: null, baseCredentialGeneration: '0' } }
}

describe('Setting.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authPrincipal.value = { ...identityMocks.principal }
    Object.keys(routerMocks.routeQuery).forEach((key) => {
      delete routerMocks.routeQuery[key]
    })
    tenantContextMocks.getActiveTenantId.mockReturnValue('9')
    userApiMocks.getCurrentUser.mockResolvedValue({ id: 1, username: 'alice', nickname: 'Alice' })
    const context = { subjectId: '1', scopeType: 'TENANT', tenantId: '9', permissionsVersion: 'epoch-1' }
    identityMocks.readSelfProfile.mockResolvedValue({ ...context, userId: '1', revision: '1', profile: { displayName: 'Alice', email: '', phone: '' } })
    identityMocks.readSelfCredential.mockResolvedValue({ ...context, userId: '1', credentialId: '3', generation: '1', realmKey: 'GLOBAL', state: 'ACTIVE', sharedAcrossScopes: true })

    identityMocks.readSelfTotp.mockResolvedValue(totpView('ABSENT', 'ABSENT'))
    securityApiMocks.getSecuritySessions.mockResolvedValue({ activeTenantId: 9, currentSessionId: 'sid-1', content: [] })
  })

  const selfCredential = {
    subjectId: '1', scopeType: 'TENANT', tenantId: '9', permissionsVersion: 'epoch-1',
    userId: '1', credentialId: '3', generation: '1', realmKey: 'GLOBAL', state: 'ACTIVE',
    sharedAcrossScopes: true, canChangePassword: true, newPasswordRules: { minLength: 12, maxUtf8Bytes: 72 },
  }

  it('requires the server change capability before collecting any password', async () => {
    identityMocks.readSelfCredential.mockResolvedValue({ ...selfCredential, canChangePassword: false })
    const wrapper = mountSetting()
    await wrapper.get('[data-test="password-tab"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('当前身份在此作用域无法修改账号密码')
    expect(wrapper.find('input[type=password]').exists()).toBe(false)
    expect(identityMocks.changeSelfPassword).not.toHaveBeenCalled()
  })

  it('separates an unavailable credential read from a denied change', async () => {
    identityMocks.readSelfCredential.mockRejectedValueOnce(new Error('temporarily unavailable')).mockResolvedValue(selfCredential)
    const wrapper = mountSetting()
    await wrapper.get('[data-test="password-tab"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('无法读取当前凭据的改密权限')
    expect(wrapper.find('input[type=password]').exists()).toBe(false)
    await wrapper.findAll('button').find(b => b.text() === '重新读取')!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('input[type=password]')).toHaveLength(3)
    expect(identityMocks.changeSelfPassword).not.toHaveBeenCalled()
  })

  it('uses the server rules, preserves explicit verification and requires a manual retry', async () => {
    identityMocks.readSelfCredential.mockResolvedValue(selfCredential)
    identityMocks.changeSelfPassword.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'test:password:change',
    } } }).mockResolvedValue({ ...selfCredential, affectedRealm: 'GLOBAL', requiresRelogin: true })
    const wrapper = mountSetting()
    await wrapper.get('[data-test="password-tab"]').trigger('click')
    await flushPromises()
    const [original, proposed, confirm] = wrapper.findAll('input[type=password]')
    const form = wrapper.findAll('form').find(node => node.find('input[type=password]').exists())!
    await original!.setValue('original')
    for (const invalid of ['a'.repeat(11), '中'.repeat(25), 'a'.repeat(12) + '\u0085']) {
      await proposed!.setValue(invalid); await confirm!.setValue(invalid)
      await form.get('input[type=checkbox]').setValue(true)
      await form.trigger('submit')
      expect(identityMocks.changeSelfPassword).not.toHaveBeenCalled()
    }
    await proposed!.setValue('中'.repeat(24)); await confirm!.setValue('中'.repeat(24))
    await form.get('input[type=checkbox]').setValue(false)
    await form.trigger('submit')
    expect(identityMocks.changeSelfPassword).not.toHaveBeenCalled()
    await form.get('input[type=checkbox]').setValue(true)
    await form.trigger('submit'); await flushPromises()
    expect(identityMocks.changeSelfPassword).toHaveBeenCalledTimes(1)
    expect(identityMocks.reset).not.toHaveBeenCalled()
    await form.trigger('submit'); await flushPromises()
    expect(identityMocks.changeSelfPassword).toHaveBeenCalledTimes(2)
    expect(identityMocks.changeSelfPassword).toHaveBeenLastCalledWith(expect.objectContaining({
      oldPassword: 'original', expectedCredentialId: '3', expectedGeneration: '1', confirmAccountChange: true,
    }))
    expect(identityMocks.reset).toHaveBeenCalledTimes(1)
    expect(routerMocks.routerPush).toHaveBeenCalledWith('/login')
  })

  it('discards session data returned after the authenticated scope changes', async () => {
    let finishOld!: (value: unknown) => void
    securityApiMocks.getSecuritySessions.mockReturnValueOnce(new Promise(resolve => { finishOld = resolve }))
      .mockResolvedValueOnce({ content: [{ sessionId: 'new-session', current: true, userAgent: 'new-scope-device' }] })
    const wrapper = mountSetting(); await flushPromises()
    authPrincipal.value = { ...identityMocks.principal, activeTenantId: '10', permissionsVersion: 'epoch-2' }
    await flushPromises()
    expect(wrapper.text()).toContain('new-scope-device')
    finishOld({ content: [{ sessionId: 'old-session', current: true, userAgent: 'old-scope-device' }] })
    await flushPromises()
    expect(wrapper.text()).toContain('new-scope-device')
    expect(wrapper.text()).not.toContain('old-scope-device')
  })

  it('shows a session read failure instead of silently claiming there are no active sessions', async () => {
    securityApiMocks.getSecuritySessions.mockRejectedValueOnce(new Error('受控会话读取失败'))
    const wrapper = mountSetting(); await flushPromises()
    expect(wrapper.text()).toContain('受控会话读取失败')
  })

  it('should render setting page title', async () => {
    const wrapper = mountSetting()
    await flushPromises()
    expect(wrapper.text()).toContain('个人设置')
    expect(userApiMocks.getCurrentUser).toHaveBeenCalled()
  })

  it('should preserve activeTenantId when navigating to totp bind', async () => {
    routerMocks.routeQuery.activeTenantId = '11'

    const wrapper = mountSetting()
    await flushPromises()

    const bindButton = wrapper.findAll('button').find((button) => button.text().includes('绑定两步验证'))
    expect(bindButton).toBeDefined()
    await bindButton!.trigger('click')

    expect(routerMocks.routerPush).toHaveBeenCalledWith({
      path: '/self/security/totp-bind',
      query: { activeTenantId: '11' },
    })
  })

  it('should load active sessions and allow revoking other sessions', async () => {
    securityApiMocks.getSecuritySessions.mockResolvedValue({
      activeTenantId: 9,
      currentSessionId: 'sid-current',
      content: [
        { sessionId: 'sid-current', current: true, userAgent: 'Chrome Current' },
        { sessionId: 'sid-other', current: false, userAgent: 'Safari Other' },
      ],
    })
    securityApiMocks.revokeOtherSecuritySessions.mockResolvedValue({ success: true, revokedCount: 1, message: '其他会话已强制下线' })

    const wrapper = mountSetting()
    await flushPromises()

    expect(securityApiMocks.getSecuritySessions).toHaveBeenCalled()
    expect(wrapper.text()).toContain('活跃会话')
    expect(wrapper.text()).toContain('Safari Other')

    const revokeOthersButton = wrapper.findAll('button').find((button) => button.text().includes('下线其他会话'))
    expect(revokeOthersButton).toBeDefined()
    await revokeOthersButton!.trigger('click')

    expect(securityApiMocks.revokeOtherSecuritySessions).toHaveBeenCalled()
  })

  it('keeps confirmed TOTP status when an equivalent principal snapshot is refreshed', async () => {
    identityMocks.readSelfTotp.mockResolvedValue(totpView('ACTIVE', 'ABSENT'))
    const wrapper = mountSetting(); await flushPromises()
    authPrincipal.value = { ...authPrincipal.value }; await flushPromises()
    expect(wrapper.text()).toContain('解绑两步验证')
    expect(identityMocks.readSelfTotp).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('reloads a changed authorization context and ignores the older response', async () => {
    let finish!: (value: unknown) => void
    identityMocks.readSelfTotp.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...totpView('ACTIVE', 'ABSENT'), permissionsVersion: 'epoch-2' })
    const wrapper = mountSetting(); await flushPromises()
    expect(wrapper.text()).not.toContain('绑定两步验证')
    authPrincipal.value = { ...authPrincipal.value, permissionsVersion: 'epoch-2' }; await flushPromises()
    expect(wrapper.text()).toContain('解绑两步验证')
    finish(totpView('ABSENT', 'ABSENT')); await flushPromises()
    expect(wrapper.text()).toContain('解绑两步验证')
    expect(identityMocks.readSelfTotp).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('does not interpret a failed TOTP read as an unbound account and allows a read-only retry', async () => {
    identityMocks.readSelfTotp.mockRejectedValueOnce(new Error('Read unavailable'))
    const wrapper = mountSetting(); await flushPromises()
    expect(wrapper.text()).not.toContain('绑定两步验证')
    identityMocks.readSelfTotp.mockResolvedValueOnce(totpView('ACTIVE', 'ABSENT'))
    await wrapper.findAll('button').find(b => b.text() === '重新读取状态')!.trigger('click'); await flushPromises()
    expect(wrapper.text()).toContain('解绑两步验证')
    expect(identityMocks.revokeSelfTotp).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('should show activated totp state only when totpActivated is true', async () => {
    identityMocks.readSelfTotp.mockResolvedValue(totpView('ACTIVE', 'ABSENT'))

    const wrapper = mountSetting()
    await flushPromises()

    expect(wrapper.text()).toContain('解绑两步验证')
    expect(wrapper.text()).not.toContain('继续绑定两步验证')
  })

  it('should show pending activation state when totp is bound but not activated', async () => {
    identityMocks.readSelfTotp.mockResolvedValue(totpView('ABSENT', 'PENDING'))

    const wrapper = mountSetting()
    await flushPromises()

    expect(wrapper.text()).toContain('继续绑定两步验证')
    expect(wrapper.text()).not.toContain('解绑两步验证')
  })
  it('retains revocation confirmation and reports configured verification without replay or factor changes', async () => {
    identityMocks.readSelfTotp.mockResolvedValue(totpView('ACTIVE', 'ABSENT'))
    identityMocks.revokeSelfTotp.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'system:self:totp:revoke',
    } } })
    const wrapper = mountSetting(); await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '解绑两步验证')!.trigger('click'); await flushPromises()
    await wrapper.findComponent(ModalStub).find('input[type="checkbox"]').setValue(true)
    await wrapper.find('[data-test="revoke-confirm"]').trigger('click'); await flushPromises()
    expect(wrapper.text()).toContain('再次确认解绑')
    expect(wrapper.text()).not.toContain('继续设置两步验证')
    expect((wrapper.findComponent(ModalStub).find('input[type="checkbox"]').element as HTMLInputElement).checked).toBe(true)
    expect(identityMocks.revokeSelfTotp).toHaveBeenCalledTimes(1)
    expect(identityMocks.reset).not.toHaveBeenCalled()
    expect(routerMocks.routerPush).not.toHaveBeenCalled()
  })

  it('revokes the current read generation and clears identity after strong invalidation', async () => {
    identityMocks.readSelfTotp.mockResolvedValue(totpView('ACTIVE', 'ABSENT'))
    identityMocks.revokeSelfTotp.mockResolvedValue({ subjectId: '1', scopeType: 'TENANT', tenantId: '9', permissionsVersion: 'epoch-1', requiresRelogin: true })
    const wrapper = mountSetting(); await flushPromises()
    const open = wrapper.findAll('button').find(button => button.text() === '解绑两步验证')
    await open!.trigger('click'); await flushPromises()
    await wrapper.findComponent(ModalStub).find('input[type="checkbox"]').setValue(true); await flushPromises();
    await wrapper.find('[data-test="revoke-confirm"]').trigger('click'); await flushPromises()
    expect(identityMocks.revokeSelfTotp).toHaveBeenCalledWith(expect.objectContaining({ expectedCredentialId: '4', expectedCredentialGeneration: '1', confirmAccountRevocation: true }))
    expect(identityMocks.reset).toHaveBeenCalled(); expect(routerMocks.routerPush).toHaveBeenCalledWith('/login')
  })

})
