import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
const projection = vi.hoisted(() => ({ visible: vi.fn((key: string) => key === 'view'), loading: { value: false } }))
const api = vi.hoisted(() => ({ list: vi.fn(), detail: vi.fn(), propose: vi.fn(), approve: vi.fn() }))
vi.mock('@tiny-platform/access-control-ui/api/policy-publication', () => ({ policyPublicationApi: api }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({ useUiActionProjection: () => projection }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user }) }))
import PolicyProposals from '@tiny-platform/access-control-ui/pages/platform/policies/PolicyProposals.vue'
import PolicyDocumentEditor from '@tiny-platform/access-control-ui/pages/platform/policies/PolicyDocumentEditor.vue'
const user = ref<Record<string, unknown> | null>(null)
const item = () => ({ id: 'proposal', baseEpoch: '1', digest: 'a'.repeat(64), proposedBy: '7', status: 'PENDING',
  createdAt: '2026-10-01T00:00:00Z', expiresAt: '2026-10-02T00:00:00Z', document: '{"review":"this exact document"}',
  approvedEpoch: null, allowedActions: ['view', 'approve'], policyEpoch: '1' })
const page = () => ({ items: [item()], page: 0, size: 20, allowedActions: ['propose'], policyEpoch: '1' })
let wrapper: VueWrapper | undefined
const create = () => wrapper = mount(PolicyProposals, { global: { stubs: {
  WorkloadSources: { template: '<section>工作负载内容</section>' },
  'a-tabs': { template: '<div><slot /></div>' },
  'a-tab-pane': { template: '<div><slot /></div>' },
  'a-card': { template: '<section><slot /></section>' },
  'a-space': { template: '<div><slot /></div>' },
  'a-alert': { props: ['message'], template: '<p role="alert">{{ message }}</p>' },
  'a-button': { props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
} } })
const button = (text: string) => wrapper!.findAll('button').find(node => node.text() === text)!
beforeEach(() => {
  vi.clearAllMocks(); projection.loading = ref(false); projection.visible.mockImplementation(key => key === 'view'); vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
  user.value = { id: '8', activeScopeType: 'PLATFORM', permissionsVersion: '1' }
  api.list.mockResolvedValue(page()); api.detail.mockResolvedValue(item()); api.approve.mockResolvedValue(undefined)
  api.propose.mockResolvedValue(item())
})
afterEach(() => { wrapper?.unmount(); wrapper = undefined; vi.useRealTimers() })
describe('Policy proposal control plane', () => {
  it('waits for navigation projection before choosing a workload-only default', async () => {
    projection.loading.value = true
    projection.visible.mockReturnValue(false)
    create(); await flushPromises()
    expect(api.list).not.toHaveBeenCalled()
    projection.visible.mockImplementation(key => key === 'workload-sources-tab')
    projection.loading.value = false
    await flushPromises()
    expect(api.list).not.toHaveBeenCalled()
    expect(wrapper!.text()).toContain('工作负载内容')
  })
  it('workload-only projection never requests or polls the policy APIs', async () => {
    projection.visible.mockImplementation(key => key === 'workload-sources-tab')
    create(); await flushPromises()
    expect(wrapper!.text()).toContain('工作负载内容')
    expect(api.list).not.toHaveBeenCalled()
    window.dispatchEvent(new Event('focus')); window.dispatchEvent(new Event('online'))
    vi.advanceTimersByTime(30_000); await flushPromises()
    expect(api.list).not.toHaveBeenCalled(); expect(api.detail).not.toHaveBeenCalled()
    expect(wrapper!.findComponent(PolicyDocumentEditor).exists()).toBe(false)
  })
  it('legacy page access uses a single server read and never polls an actual 403', async () => {
    projection.visible.mockReturnValue(false); api.list.mockRejectedValue({ response: { status: 403 } })
    create(); await flushPromises()
    expect(api.list).toHaveBeenCalledTimes(1); expect(wrapper!.text()).not.toContain('工作负载内容')
    window.dispatchEvent(new Event('online')); vi.advanceTimersByTime(30_000); await flushPromises()
    expect(api.list).toHaveBeenCalledTimes(1)
  })

  it('keeps the editor mounted during background refresh and blocks submission until it finishes', async () => {
    create(); await flushPromises()
    const editor = wrapper!.findComponent(PolicyDocumentEditor).vm.$.uid
    let complete!: (value: unknown) => void
    api.list.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
    window.dispatchEvent(new Event('online')); await flushPromises()
    expect(wrapper!.findComponent(PolicyDocumentEditor).vm.$.uid).toBe(editor)
    expect(button('提交提案').attributes('disabled')).toBeDefined()
    complete(page()); await flushPromises()
    expect(wrapper!.findComponent(PolicyDocumentEditor).vm.$.uid).toBe(editor)
    expect(api.propose).not.toHaveBeenCalled()
  })

  it('loads persisted configuration into the draft without submitting and preserves edits on refresh', async () => {
    const document = JSON.stringify({ schemaVersion: 2, release: { epoch: 2, configurationChanges: { operations: [], baselines: [] } } })
    api.list.mockResolvedValue({ ...page(), configurationDocument: document })
    create(); await flushPromises()
    await button('载入当前配置').trigger('click'); await flushPromises()
    expect((wrapper!.find('textarea').element as HTMLTextAreaElement).value).toBe(document)
    expect(api.propose).not.toHaveBeenCalled()
    await wrapper!.find('textarea').setValue('customer draft')
    window.dispatchEvent(new Event('online')); await flushPromises()
    expect((wrapper!.find('textarea').element as HTMLTextAreaElement).value).toBe('customer draft')
    expect(api.propose).not.toHaveBeenCalled()
  })

  it('keeps candidate and reviewed context across equivalent principal snapshot replacement', async () => {
    create(); await flushPromises()
    await wrapper!.find('textarea').setValue('candidate retained')
    await button('审阅').trigger('click'); await flushPromises()
    user.value = { ...user.value, completedFactors: ['PASSWORD'] }; await flushPromises()
    expect((wrapper!.find('textarea').element as HTMLTextAreaElement).value).toBe('candidate retained')
    expect(wrapper!.text()).toContain('this exact document')
    expect(api.propose).not.toHaveBeenCalled()
    expect(api.approve).not.toHaveBeenCalled()
  })
  it('clears candidate on real authorization version change', async () => {
    create(); await flushPromises()
    await wrapper!.find('textarea').setValue('old candidate')
    user.value = { ...user.value, permissionsVersion: '2' }; await flushPromises()
    expect((wrapper!.find('textarea').element as HTMLTextAreaElement).value).toBe('')
    expect(api.propose).not.toHaveBeenCalled()
  })
  it('shows integer authoring guidance and submits large integer strings unchanged', async () => {
    create(); await flushPromises()
    expect(wrapper!.text()).toContain('整数条件格式')
    const document = '{"kind":"integer","value":"9223372036854775807"}'
    await wrapper!.find('textarea').setValue(document)
    await button('提交提案').trigger('click'); await flushPromises()
    expect(api.propose).toHaveBeenCalledWith('1', document)
  })

  it('uses server actions and sends the exact reviewed digest', async () => {
    create(); await flushPromises()
    await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(api.approve).toHaveBeenCalledWith('proposal', 'a'.repeat(64))
    expect(api.approve).toHaveBeenCalledTimes(1)
  })
  it('hides approval after current projection revocation and refreshes on reconnect', async () => {
    create(); await flushPromises()
    await button('审阅').trigger('click'); await flushPromises()
    api.detail.mockResolvedValue({ ...item(), allowedActions: ['view'] })
    window.dispatchEvent(new Event('online')); await flushPromises()
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
    expect(api.approve).not.toHaveBeenCalled()
  })
  it('ignores a late detail response after an identity change', async () => {
    let resolve!: (value: unknown) => void
    api.detail.mockImplementationOnce(() => new Promise(value => { resolve = value }))
    create(); await flushPromises()
    await button('审阅').trigger('click')
    user.value = { id: '9', activeScopeType: 'TENANT', permissionsVersion: '2' }; await flushPromises()
    resolve(item()); await flushPromises()
    expect(wrapper!.text()).not.toContain('this exact document')
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
    expect(wrapper!.find('textarea').exists()).toBe(false)
  })
  it('never restores stale queue actions after a newer refresh', async () => {
    let resolve!: (value: unknown) => void
    api.list.mockImplementationOnce(() => new Promise(value => { resolve = value }))
    create()
    api.list.mockResolvedValue({ ...page(), items: [], allowedActions: [] })
    user.value = { id: '8', activeScopeType: 'PLATFORM', permissionsVersion: '2' }; await flushPromises()
    resolve(page()); await flushPromises()
    expect(wrapper!.find('textarea').exists()).toBe(false)
    expect(wrapper!.text()).not.toContain('proposal')
  })
  it('requires fresh review after approval failure and does not retry', async () => {
    api.approve.mockRejectedValue(new Error('current source revoked'))
    create(); await flushPromises(); await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(api.approve).toHaveBeenCalledTimes(1)
    expect(wrapper!.text()).toContain('发布未完成')
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
  })
  it('retains the reviewed proposal on structured 428 and requires a manual second approval', async () => {
    api.approve.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:policy:approve',
    } } }).mockResolvedValueOnce(undefined)
    create(); await flushPromises(); await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(wrapper!.text()).toContain('已保留当前提案和已审阅摘要')
    expect(wrapper!.text()).toContain('this exact document')
    const reads = api.detail.mock.calls.length
    window.dispatchEvent(new Event('focus')); window.dispatchEvent(new Event('online'))
    await vi.advanceTimersByTimeAsync(30_000); await flushPromises()
    expect(api.detail).toHaveBeenCalledTimes(reads)
    expect(api.approve).toHaveBeenCalledTimes(1)
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(api.approve).toHaveBeenNthCalledWith(2, 'proposal', 'a'.repeat(64))
  })
  it('clears retained approval when the authenticated subject changes', async () => {
    api.approve.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:policy:approve',
    } } })
    create(); await flushPromises(); await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    user.value = { id: '9', activeScopeType: 'PLATFORM', permissionsVersion: '1' }
    await flushPromises()
    expect(wrapper!.text()).not.toContain('this exact document')
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
    expect(api.approve).toHaveBeenCalledTimes(1)
  })
  it('does not preserve approval for unrelated 428 errors', async () => {
    api.approve.mockRejectedValueOnce({ response: { status: 428, data: { code: 'OTHER_PRECONDITION' } } })
    create(); await flushPromises(); await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
  })
  it('retains candidate and base version on 428 without replaying submission', async () => {
    api.propose.mockRejectedValueOnce({ response: { status: 428, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:policy:propose',
    } } })
    create(); await flushPromises()
    await wrapper!.find('textarea').setValue('private draft')
    await button('提交提案').trigger('click'); await flushPromises()
    window.dispatchEvent(new Event('focus')); await flushPromises()
    expect((wrapper!.find('textarea').element as HTMLTextAreaElement).value).toBe('private draft')
    expect(api.propose).toHaveBeenCalledTimes(1)
    await button('提交提案').trigger('click'); await flushPromises()
    expect(api.propose).toHaveBeenNthCalledWith(2, '1', 'private draft')
  })
  it.each([403, 409, 429])('does not treat status %s as a resumable verification challenge', async (status) => {
    api.approve.mockRejectedValue({ response: { status, data: {
      code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:policy:approve',
    } } })
    create(); await flushPromises(); await button('审阅').trigger('click'); await flushPromises()
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(wrapper!.text()).not.toContain('批准并发布已审阅版本')
    expect(api.approve).toHaveBeenCalledTimes(1)
  })
  it('invalidates review and draft when authorities change without a version bump', async () => {
    user.value = { ...user.value, authorities: ['platform:policy:propose'] }
    create(); await flushPromises()
    await wrapper!.find('textarea').setValue('old private draft')
    await button('审阅').trigger('click'); await flushPromises()
    api.list.mockResolvedValue({ ...page(), items: [], allowedActions: [] })
    user.value = { ...user.value, authorities: [] }
    // The same-tick handler still exists in the DOM, but may not submit old authority.
    await button('批准并发布已审阅版本').trigger('click'); await flushPromises()
    expect(api.approve).not.toHaveBeenCalled()
    expect(wrapper!.text()).not.toContain('this exact document')
    expect(wrapper!.find('textarea').exists()).toBe(false)
  })
  it.each([{ activeTenantId: '9' }, { activeScopeId: '9' }])('rejects mixed platform context %s', async (mixed) => {
    user.value = { ...user.value, ...mixed }
    create(); await flushPromises()
    expect(api.list).not.toHaveBeenCalled()
    expect(wrapper!.find('textarea').exists()).toBe(false)
  })
  it('does not let an old mutation completion unlock a newer identity mutation', async () => {
    let finishOld!: (value: unknown) => void
    let finishNew!: (value: unknown) => void
    api.propose.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
      .mockImplementationOnce(() => new Promise(resolve => { finishNew = resolve }))
    create(); await flushPromises()
    await wrapper!.find('textarea').setValue('first')
    await button('提交提案').trigger('click')
    user.value = { ...user.value, id: '9' }; await flushPromises()
    await wrapper!.find('textarea').setValue('second')
    await button('提交提案').trigger('click')
    expect(api.propose).toHaveBeenCalledTimes(2)
    finishOld(item()); await flushPromises()
    await button('提交提案').trigger('click')
    expect(api.propose).toHaveBeenCalledTimes(2)
    expect(wrapper!.text()).not.toContain('已提交')
    finishNew(item()); await flushPromises()
    expect(wrapper!.text()).toContain('已提交')
  })
})
