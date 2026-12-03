import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ read: vi.fn(), setup: vi.fn(), activate: vi.fn(), reset: vi.fn(), replace: vi.fn(), status: vi.fn(), dismiss: vi.fn() }))
vi.mock('@tiny-platform/identity-ui/api/security', () => ({ getSecurityStatus: mocks.status }))
vi.mock('@tiny-platform/identity-ui/api/optionalMfaReminder', () => ({ dismissOptionalMfaReminder: mocks.dismiss }))
const principal = ref<any>(null)
vi.mock('vue-router', () => ({ useRouter: () => ({ replace: mocks.replace }), useRoute: () => ({ query: { redirect: '/profile/setting' } }) }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: principal }), resetSessionPrincipal: mocks.reset }))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  readSelfTotp: mocks.read, setupSelfTotp: mocks.setup, activateSelfTotp: mocks.activate,
}))
import TotpBind from './TotpBind.vue'
const UUID = '12345678-1234-1234-1234-123456789abc'
const URI = 'otpauth://totp/Owned:alice?secret=JBSWY3DPEHPK3PXP&issuer=Owned'
const wrappers: VueWrapper[] = []
function context() { return { subjectId: '7', scopeType: principal.value.activeScopeType, tenantId: principal.value.activeScopeType === 'TENANT' ? String(principal.value.activeTenantId) : null, permissionsVersion: principal.value.permissionsVersion } }
function view(shared = false) { return { ...context(), credential: { userId: '7', credentialId: shared ? '91' : null, generation: shared ? '2' : '0', realmKey: shared ? 'GLOBAL' : 'TENANT:11', state: shared ? 'ACTIVE' : 'ABSENT', sharedAcrossScopes: shared }, enrollment: { enrollmentId: null, revision: '0', state: 'ABSENT', expiresAt: null, baseCredentialId: null, baseCredentialGeneration: '0' } } }
function pending(original = view()) { return { ...original, enrollment: { enrollmentId: UUID, revision: '1', state: 'PENDING', expiresAt: new Date(Date.now() + 60_000).toISOString(), baseCredentialId: original.credential.credentialId, baseCredentialGeneration: original.credential.generation } } }
function mounted() { const wrapper = mount(TotpBind, { global: { stubs: { AQrcode: { name: 'LocalQr', props: ['value'], template: '<div data-testid="local-qr" />' } } } }); wrappers.push(wrapper); return wrapper }
async function settled() { await flushPromises(); await nextTick() }
async function start(wrapper: VueWrapper) { await wrapper.get('[data-testid="setup"]').trigger('click'); await settled() }
beforeEach(() => {
  vi.useRealTimers(); vi.clearAllMocks()
  mocks.status.mockResolvedValue({ forceMfa: false, disableMfa: false, totpActivated: false, requireTotp: false })
  principal.value = { userId: '7', activeScopeType: 'TENANT', activeTenantId: '11', permissionsVersion: 'pv1' }
  mocks.read.mockImplementation(async () => view())
  mocks.setup.mockImplementation(async () => ({ ...context(), view: pending(), otpauthUri: URI }))
  mocks.activate.mockImplementation(async () => ({ ...context(), requiresRelogin: true }))
  mocks.reset.mockImplementation(() => { principal.value = null }); mocks.replace.mockResolvedValue(undefined)
})
afterEach(() => { for (const wrapper of wrappers.splice(0)) wrapper.unmount(); vi.useRealTimers() })
describe('native TOTP enrollment', () => {
  it('keeps QR and login after a rejected code and permits a corrected attempt', async () => {
    const wrapper = mounted(); await settled(); await start(wrapper)
    mocks.activate.mockRejectedValueOnce({ response: { status: 422, data: { code: 'TOTP_ENROLLMENT_CODE_REJECTED' } } })
    await wrapper.get('input').setValue('123456'); await wrapper.get('form').trigger('submit'); await settled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(true)
    expect(wrapper.get('[role="alert"]').text()).toContain('验证码未通过')
    expect((wrapper.get('input').element as HTMLInputElement).value).toBe('')
    expect(mocks.reset).not.toHaveBeenCalled(); expect(mocks.replace).not.toHaveBeenCalled()
    await wrapper.get('input').setValue('234567'); await wrapper.get('form').trigger('submit'); await settled()
    expect(mocks.activate).toHaveBeenCalledTimes(2); expect(mocks.reset).toHaveBeenCalledOnce()
    expect(mocks.replace).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/profile/setting' } })
  })

  it('keeps pending QR and activation input on configured verification, without automatic replay', async () => {
    const wrapper = mounted(); await settled(); await start(wrapper)
    mocks.activate.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'system:self:totp:activate',
    } } })
    await wrapper.get('input').setValue('123456')
    await wrapper.get('form').trigger('submit'); await settled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(true)
    expect((wrapper.get('input').element as HTMLInputElement).value).toBe('123456')
    expect(wrapper.get('[role="alert"]').text()).toContain('再次确认激活')
    expect(mocks.activate).toHaveBeenCalledTimes(1)
    expect(mocks.reset).not.toHaveBeenCalled()
    expect(mocks.replace).not.toHaveBeenCalled()
    const intent = mocks.activate.mock.calls[0]
    await wrapper.get('form').trigger('submit'); await settled()
    expect(mocks.activate).toHaveBeenCalledTimes(2)
    expect(mocks.activate.mock.calls[1]).toEqual(intent)
  })

  it('shows equivalent manual setup text and copies only the key, clearing it on refresh', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    try {
      const wrapper = mounted(); await settled(); await start(wrapper)
      expect(wrapper.get('[data-testid="manual-setup"]').text()).toContain('alice')
      expect(wrapper.get('[data-testid="setup-secret"]').text()).toBe('JBSWY3DPEHPK3PXP')
      await wrapper.get('[data-testid="copy-secret"]').trigger('click'); await settled()
      expect(writeText).toHaveBeenCalledWith('JBSWY3DPEHPK3PXP')
      await wrapper.get('[data-testid="refresh"]').trigger('click'); await settled()
      expect(wrapper.find('[data-testid="manual-setup"]').exists()).toBe(false)
    } finally { vi.unstubAllGlobals() }
  })
  it('optional unbound users can continue without manufacturing a factor', async () => {
    const wrapper = mounted(); await settled()
    await wrapper.get('[data-testid="skip"]').trigger('click'); await settled()
    expect(mocks.dismiss).toHaveBeenCalledOnce()
    expect(mocks.replace).toHaveBeenCalledWith({ path: '/bootstrap', query: { redirect: '/profile/setting' } })
    expect(mocks.activate).not.toHaveBeenCalled()
    expect(mocks.reset).not.toHaveBeenCalled()
  })
  it('required mode cannot be skipped even if it changes after display', async () => {
    const wrapper = mounted(); await settled()
    mocks.status.mockResolvedValue({ forceMfa: true, disableMfa: false, totpActivated: false, requireTotp: true })
    await wrapper.get('[data-testid="skip"]').trigger('click'); await settled()
    expect(mocks.dismiss).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="skip"]').exists()).toBe(false)
  })
  it('offers resume for a pending enrollment after the local QR is lost', async () => {
    mocks.read.mockResolvedValueOnce(pending())
    const wrapper = mounted(); await settled()
    expect(wrapper.get('[data-testid="setup"]').text()).toContain('继续绑定')
    expect(mocks.setup).not.toHaveBeenCalled()
    await start(wrapper)
    expect(mocks.setup.mock.calls[0][0]).toMatchObject({ expectedEnrollmentId: UUID, expectedEnrollmentRevision: '1' })
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(true)
  })
  it('retains setup intent for configured verification and requires manual resubmission', async () => {
    mocks.setup.mockRejectedValueOnce({ response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'system:self:totp:setup' } } })
    const wrapper = mounted(); await settled(); await start(wrapper)
    expect(wrapper.get('[role="alert"]').text()).toContain('完成二次验证')
    expect(mocks.replace).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false)
    expect(mocks.setup).toHaveBeenCalledTimes(1)
    const intent = mocks.setup.mock.calls[0][0]
    await start(wrapper)
    expect(mocks.setup).toHaveBeenCalledTimes(2)
    expect(mocks.setup.mock.calls[1][0]).toEqual(intent)
  })
  it('only reads on entry and renders explicit setup QR locally', async () => {
    const wrapper = mounted(); await settled()
    expect(mocks.read).toHaveBeenCalledOnce(); expect(mocks.setup).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false)
    await start(wrapper)
    expect(wrapper.getComponent({ name: 'LocalQr' }).props('value')).toBe(URI)
    expect(mocks.setup.mock.calls[0][0]).toMatchObject({ expectedCredentialGeneration: '0', expectedEnrollmentId: null, expectedEnrollmentRevision: '0' })
    expect(mocks.setup.mock.calls[0][0].commandId).toMatch(/^[a-f0-9-]{36}$/)
    expect(wrapper.find('img').exists()).toBe(false); expect(wrapper.find('form[action]').exists()).toBe(false)
  })
  it('activates generation/revision CAS then clears secret and session for login', async () => {
    const wrapper = mounted(); await settled(); await start(wrapper)
    await wrapper.get('input').setValue('123456'); await wrapper.get('form').trigger('submit'); await settled()
    expect(mocks.activate).toHaveBeenCalledWith(UUID, expect.objectContaining({ expectedEnrollmentRevision: '1', expectedCredentialGeneration: '0', totpCode: '123456' }))
    expect(mocks.reset).toHaveBeenCalledOnce(); expect(mocks.replace).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/profile/setting' } })
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false); expect(wrapper.find('input').exists()).toBe(false)
  })
  it('discards delayed setup after authorization version changes', async () => {
    let resolve!: (value: unknown) => void
    const original = view(); mocks.setup.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    const wrapper = mounted(); await settled(); await wrapper.get('[data-testid="setup"]').trigger('click')
    principal.value = { ...principal.value, permissionsVersion: 'pv2' }; await settled()
    resolve({ ...original, view: pending(original), otpauthUri: URI }); await settled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false); expect(mocks.activate).not.toHaveBeenCalled(); expect(mocks.reset).not.toHaveBeenCalled()
  })
  it('scope change destroys pending QR and stale activation cannot reset new actor context', async () => {
    let resolve!: (value: unknown) => void
    const wrapper = mounted(); await settled(); await start(wrapper)
    const previous = context(); mocks.activate.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    await wrapper.get('input').setValue('123456'); await wrapper.get('form').trigger('submit')
    principal.value = { ...principal.value, activeTenantId: '12', permissionsVersion: 'pv12' }; await settled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false)
    resolve({ ...previous, requiresRelogin: true }); await settled()
    expect(mocks.reset).not.toHaveBeenCalled(); expect(mocks.replace).not.toHaveBeenCalled()
  })
  it('shows account-wide binding without separate scope enrollment', async () => {
    mocks.read.mockResolvedValueOnce(view(true)); const wrapper = mounted(); await settled()
    expect(wrapper.text()).toContain('同一个验证器'); expect(wrapper.text()).not.toContain('单独设置'); await start(wrapper)
    expect(mocks.setup.mock.calls[0][0].expectedCredentialGeneration).toBe('2')
  })
  it('activates against the same account credential generation', async () => {
    const selected = view(true); const enrollment = pending(selected)
    enrollment.enrollment.baseCredentialId = selected.credential.credentialId; enrollment.enrollment.baseCredentialGeneration = '2'
    mocks.read.mockResolvedValueOnce(selected); mocks.setup.mockResolvedValueOnce({ ...context(), view: enrollment, otpauthUri: URI })
    const wrapper = mounted(); await settled(); await start(wrapper)
    await wrapper.get('input').setValue('123456'); await wrapper.get('form').trigger('submit'); await settled()
    expect(mocks.setup.mock.calls[0][0].expectedCredentialGeneration).toBe('2')
    expect(mocks.activate.mock.calls[0][1].expectedCredentialGeneration).toBe('2')
  })
  it('retains setup command UUID for transport retry', async () => {
    mocks.setup.mockRejectedValueOnce(new Error('network'))
    const wrapper = mounted(); await settled(); await start(wrapper); await start(wrapper)
    expect(mocks.setup.mock.calls[0][0]).toEqual(mocks.setup.mock.calls[1][0])
  })
  it('refuses external QR URL and never leaks through an image', async () => {
    mocks.setup.mockResolvedValueOnce({ ...context(), view: pending(), otpauthUri: 'https://external.example/qr?secret=secret' })
    const wrapper = mounted(); await settled(); await start(wrapper)
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false); expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.get('[role="alert"]').text()).toContain('无法设置')
  })
  it('expires pending material locally without changing server credential state', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] })
    const wrapper = mounted(); await settled(); await start(wrapper)
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(true)
    await vi.advanceTimersByTimeAsync(60_001); await settled()
    expect(wrapper.find('[data-testid="local-qr"]').exists()).toBe(false)
    expect(wrapper.get('[role="alert"]').text()).toContain('过期')
    expect(wrapper.get('[data-testid="credential-state"]').text()).toContain('尚未绑定验证器')
    expect(mocks.activate).not.toHaveBeenCalled()
  })
  it('discards another actor read and uses real login without manufacturing factors', async () => {
    mocks.read.mockResolvedValueOnce({ ...view(), subjectId: '8' }); const wrapper = mounted(); await settled()
    expect(wrapper.get('[data-testid="setup"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-testid="login"]').trigger('click'); await settled()
    expect(mocks.reset).toHaveBeenCalledOnce(); expect(mocks.replace).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/profile/setting' } }); expect(mocks.setup).not.toHaveBeenCalled()
  })
})
