import { describe, it, beforeEach, expect, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import TenantCreateWizard from '@tiny-platform/tenant-ui/pages/tenant/TenantCreateWizard.vue'
const host = vi.hoisted(() => ({ user: undefined as unknown, get: vi.fn(), post: vi.fn(), push: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: host.user }) }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: { get: host.get, post: host.post } }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: host.push }) }))
const publication = { templateAssetId: '5', templateVersion: '2', templateKey: 'native', templateSha256: 'a'.repeat(64) }
const receipt = { confirmationId: '00000000-0000-4000-8000-000000000042', processDefinitionId: 'native:2', inputHash: 'b'.repeat(64), scopeType: 'PLATFORM', recordTenantId: null, preview: { tenantCode: 'native-tenant', initialAdministratorCredential: '已由服务端受限准备' } }
const Field = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
const NumberField = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', Number($event.target.value))" />' })
const Select = defineComponent({ props: ['value', 'options'], emits: ['update:value', 'change'], template: '<select :value="value" @change="$emit(\'update:value\', $event.target.value); $emit(\'change\', $event.target.value)"><option value="">Choose</option><option v-for="item in options" :key="item.value" :value="item.value">{{item.label}}</option></select>' })
function mountWizard() { return mount(TenantCreateWizard, { global: { stubs: { 'a-alert': { props: ['message'], template: '<p>{{message}}</p>' }, 'a-form': { template: '<div><slot/></div>' }, 'a-form-item': { template: '<div><slot/></div>' }, 'a-space': { template: '<div><slot/></div>' }, 'a-button': { props: ['disabled'], template: '<button :disabled="disabled"><slot/></button>' }, 'a-input': Field, 'a-input-password': Field, 'a-textarea': Field, 'a-input-number': NumberField, 'a-select': Select } } }) }
async function next(wrapper: ReturnType<typeof mountWizard>) {
  const button = wrapper.findAll('button').find(node => node.text() === '下一步')
  expect(button).toBeDefined(); await button!.trigger('click'); await flushPromises()
}
async function fillBasic(wrapper: ReturnType<typeof mountWizard>) {
  await flushPromises()
  for (const [field, value] of Object.entries({ title: 'Native tenant', reason: 'Explicit baseline', code: 'native-tenant', name: 'Native tenant', plan: 'STANDARD', users: '10', storage: '100' })) await wrapper.get(`[data-test="wizard-${field}"]`).setValue(value)
  await next(wrapper)
}
async function fill(wrapper: ReturnType<typeof mountWizard>) {
  await fillBasic(wrapper); await wrapper.get('[data-test="wizard-baseline"]').setValue('5:2'); await flushPromises(); await next(wrapper)
  for (const [field, value] of Object.entries({ admin: 'native_admin', password: 'Secret123', 'confirm-password': 'Secret123' })) await wrapper.get(`[data-test="wizard-${field}"]`).setValue(value)
  await next(wrapper)
}
beforeEach(() => {
  vi.clearAllMocks(); host.user = ref({ id: '7', activeScopeType: 'PLATFORM', activeTenantId: null, activeScopeId: null, permissionsVersion: 'v1' })
  host.get.mockImplementation((url: string) => {
    if (url === '/process/definitions') return Promise.resolve({ content: [{ id: 'native:2', key: 'platform_tenant_onboarding', version: 2 }] })
    if (url === '/platform/tenant-baselines') return Promise.resolve({ items: [publication], total: 1 })
    if (url === '/platform/tenant-baselines/5') return Promise.resolve({ publication, payload: { templateKind: 'TENANT_BASELINE' } })
    throw new Error('Unexpected endpoint')
  })
  host.post.mockImplementation((url: string) => Promise.resolve(url.endsWith('/precheck') ? receipt : { status: 'PENDING_APPROVAL', requestId: '42', processInstanceId: 'instance-1' }))
})
describe('native tenant onboarding wizard', () => {
  it('reads controlled exact baseline and commits only original opaque receipt', async () => {
    const wrapper = mountWizard(); await fill(wrapper); await wrapper.get('[data-test="wizard-precheck"]').trigger('click'); await flushPromises()
    const prepared = host.post.mock.calls[0]![1]
    expect(prepared.expectedDefinitionId).toBe('native:2'); expect(prepared.input.templateAssetId).toBe('5'); expect(prepared.input.templateVersion).toBe('2'); expect(prepared.input.templateSha256).toBe(publication.templateSha256)
    expect(wrapper.get('[data-test="wizard-server-preview"]').text()).not.toContain('Secret123')
    await wrapper.get('[data-test="wizard-submit-create"]').trigger('click'); await flushPromises()
    expect(host.post.mock.calls[1]).toEqual(['/sys/tenants', { expectedDefinitionId: 'native:2', confirmationId: '00000000-0000-4000-8000-000000000042' }])
    expect(wrapper.get('[data-test="wizard-submit-success"]').text()).toContain('等待审批'); expect(wrapper.text()).not.toContain('租户创建成功'); expect(host.push).not.toHaveBeenCalled(); wrapper.unmount()
  })
  it('discards prepared confirmation when current permission version changes', async () => {
    const wrapper = mountWizard(); await fill(wrapper); await wrapper.get('[data-test="wizard-precheck"]').trigger('click'); await flushPromises()
    ;(host.user as ReturnType<typeof ref>).value = { id: '7', activeScopeType: 'PLATFORM', permissionsVersion: 'v2' }; await flushPromises()
    expect(wrapper.find('[data-test="wizard-submit-create"]').exists()).toBe(false); expect(host.post).toHaveBeenCalledTimes(1); wrapper.unmount()
  })
  it('does not adopt a detail response from a previous authorization context', async () => {
    let resolve!: (value: unknown) => void; host.get.mockImplementation((url: string) => url === '/process/definitions' ? Promise.resolve({ content: [{ id: 'native:2', key: 'platform_tenant_onboarding', version: 2 }] }) : url === '/platform/tenant-baselines' ? Promise.resolve({ items: [publication], total: 1 }) : new Promise(r => { resolve = r }))
    const wrapper = mountWizard(); await fillBasic(wrapper); await wrapper.get('[data-test="wizard-baseline"]').setValue('5:2'); await flushPromises()
    ;(host.user as ReturnType<typeof ref>).value = { id: '8', activeScopeType: 'TENANT', activeTenantId: '9', activeScopeId: '9', permissionsVersion: 'v2' }; await flushPromises(); resolve({ publication, payload: { secret: 'old-context' } }); await flushPromises()
    expect(wrapper.text()).not.toContain('old-context'); expect(wrapper.find('[data-test="wizard-precheck"]').exists()).toBe(false); expect(wrapper.findAll('button').find(node => node.text() === '下一步')!.attributes('disabled')).toBeDefined(); expect(host.post).not.toHaveBeenCalled(); wrapper.unmount()
  })
})
