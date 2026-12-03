import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ user: null as any, read: vi.fn(), viewRead: vi.fn(), write: vi.fn(), create: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks }))
vi.mock('ant-design-vue', () => ({ message: { error: vi.fn(), success: vi.fn(), info: vi.fn() } }))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  readGlobalIdentity: mocks.viewRead, readGlobalIdentityForEdit: mocks.read, writeGlobalIdentity: mocks.write, createGlobalIdentity: mocks.create,
}))
vi.mock('../usePlatformUserPresentation', () => ({ usePlatformUserPresentation: () => ({
  visible: (key: string) => mocks.user.value.authorities.includes({ 'identity-view': 'platform:identity:view', 'identity-edit': 'platform:identity:edit', 'identity-create': 'platform:identity:create' }[key]),
}) }))
import Editor from './GlobalIdentityEditor.vue'
const Input = defineComponent({ props: ['value', 'disabled'], emits: ['update:value'], template: '<input :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />' })
const Switch = defineComponent({ props: ['checked', 'disabled'], template: '<input type="checkbox" :checked="checked" :disabled="disabled" />' })
const Box = defineComponent({ template: '<div><slot /></div>' })
const Button = defineComponent({ emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>' })
const Form = defineComponent({ props: ['model'], emits: ['finish'], template: `<form @submit.prevent="model && $emit('finish')"><slot /></form>` })
const envelope = { subjectId: '7', scopeType: 'PLATFORM', tenantId: null, permissionsVersion: 'v1' }
const view = { ...envelope, userId: '12', revision: '9', builtin: false, editPresentation: { state: 'AVAILABLE', editableFields: ['username','enabled','accountNonExpired','accountNonLocked','credentialsNonExpired'] }, definition: { username: 'alice', userCode: 'ALICE',
  enabled: true, accountNonExpired: true, accountNonLocked: true, credentialsNonExpired: true } }
const mountEditor = (autoLoad = false) => mount(Editor, { props: { userId: '12', autoLoad }, global: { stubs: {
  'a-card': Box, 'a-form': Form, 'a-form-item': Box, 'a-button': Button, 'a-input': Input, 'a-switch': Switch,
} } })
describe('global identity control boundary', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.user = ref({ id: '7', activeScopeType: 'PLATFORM', permissionsVersion: 'v1',
      authorities: ['platform:identity:view', 'platform:identity:edit'] })
    mocks.read.mockResolvedValue(view)
    mocks.viewRead.mockResolvedValue(view)
    mocks.write.mockResolvedValue(view)
  })
  it('automatically reads only the identity endpoint and clears on scope change', async () => {
    const wrapper = mountEditor(true)
    await flushPromises()
    expect(mocks.read).toHaveBeenCalledWith('12')
    expect(wrapper.find('form').exists()).toBe(true)
    mocks.user.value.activeScopeId = '20'
    await flushPromises()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(mocks.write).not.toHaveBeenCalled()
  })
  it('reads an independent revision before submitting global flags without tenant profile or credentials', async () => {
    const wrapper = mountEditor()
    expect(wrapper.find('form').exists()).toBe(false)
    await wrapper.find('button').trigger('click'); await flushPromises()
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith('12', expect.objectContaining({ expectedRevision: '9', definition: view.definition }))
    const command = mocks.write.mock.calls[0][1]
    expect(command).not.toHaveProperty('profile')
    expect(command).not.toHaveProperty('password')
    expect(command).not.toHaveProperty('roleIds')
  })
  it('does not expose an unreachable account creation branch in user governance', () => {
    mocks.user.value.authorities = ['platform:identity:create']
    const wrapper = mountEditor()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(wrapper.find('button').exists()).toBe(false)
    expect(mocks.create).not.toHaveBeenCalled()
  })
  it('clears a loaded account form when both edit and independent view are revoked', async () => {
    const wrapper = mountEditor()
    await wrapper.find('button').trigger('click'); await flushPromises()
    expect(wrapper.find('form').exists()).toBe(true)
    mocks.user.value.authorities = []; await flushPromises()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(wrapper.find('button').exists()).toBe(false)
  })

  it('loads and saves with edit alone without requesting an independent view', async () => {
    mocks.user.value.authorities = ['platform:identity:edit']
    const wrapper = mountEditor(true); await flushPromises()
    expect(mocks.read).toHaveBeenCalledWith('12')
    expect(mocks.viewRead).not.toHaveBeenCalled()
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1)
  })
  it('keeps independent viewing read-only when editing is absent', async () => {
    mocks.user.value.authorities = ['platform:identity:view']
    const wrapper = mountEditor(true); await flushPromises()
    expect(mocks.viewRead).toHaveBeenCalledWith('12')
    expect(mocks.read).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('保存账号')
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(mocks.write).not.toHaveBeenCalled()
  })

  it('makes a builtin username readonly and never submits the builtin marker', async () => {
    mocks.read.mockResolvedValue({ ...view, builtin: true })
    const wrapper = mountEditor()
    await wrapper.find('button').trigger('click'); await flushPromises()
    expect(wrapper.find('input').element.disabled).toBe(true)
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(mocks.write.mock.calls[0][1]).not.toHaveProperty('builtin')
    expect(mocks.write.mock.calls[0][1].definition).not.toHaveProperty('builtin')
  })

  it('keeps an object denied by the server readonly even when the edit entry exists', async () => {
    mocks.read.mockResolvedValue({ ...view, editPresentation: { state: 'UNAVAILABLE', editableFields: [] } })
    const w=mountEditor(true); await flushPromises()
    expect(w.findAll('input').every(input => input.element.disabled)).toBe(true)
    expect(w.text()).not.toContain('保存账号')
    await w.find('form').trigger('submit'); await flushPromises()
    expect(mocks.write).not.toHaveBeenCalled()
  })
  it('does not invent editability when the server projection is absent', async () => {
    mocks.read.mockResolvedValue({ ...view, editPresentation: undefined })
    const w=mountEditor(true); await flushPromises()
    expect(w.findAll('input').every(input => input.element.disabled)).toBe(true)
    expect(w.text()).not.toContain('保存账号')
  })
  it('does not let a late response restore editing after authorization changes', async () => {
    let resolve!: (v: unknown) => void
    mocks.read.mockImplementationOnce(() => new Promise(r => { resolve=r }))
    const w=mountEditor(true); await flushPromises()
    mocks.user.value.permissionsVersion='v2'; await flushPromises()
    resolve(view); await flushPromises()
    expect(w.find('form').exists()).toBe(false)
    expect(mocks.write).not.toHaveBeenCalled()
  })
  it('does not expose global mutation under tenant scope', () => {
    mocks.user.value.activeScopeType = 'TENANT'
    mocks.user.value.activeTenantId = '11'
    const wrapper = mountEditor()
    expect(wrapper.find('button').exists()).toBe(false)
    expect(mocks.read).not.toHaveBeenCalled()
    expect(mocks.write).not.toHaveBeenCalled()
  })
  it('invalidates the controlled definition before submit when permission version changes', async () => {
    const wrapper = mountEditor()
    await wrapper.find('button').trigger('click'); await flushPromises()
    mocks.user.value.permissionsVersion = 'v2'; await flushPromises()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(mocks.write).not.toHaveBeenCalled()
  })

it('retains edited identity and revision only for a structured challenge until a second manual save', async () => {
  mocks.write.mockRejectedValueOnce({ response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'platform:identity:edit' } } })
  const w = mountEditor(true); await flushPromises()
  await w.find('input').setValue('draft-name')
  await w.find('form').trigger('submit'); await flushPromises()
  expect((w.find('input').element as HTMLInputElement).value).toBe('draft-name')
  expect(mocks.write).toHaveBeenCalledTimes(1)
  window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed')); await flushPromises()
  expect(mocks.write).toHaveBeenCalledTimes(1)
  await w.find('form').trigger('submit'); await flushPromises()
  expect(mocks.write).toHaveBeenLastCalledWith('12', expect.objectContaining({ expectedRevision: '9', definition: expect.objectContaining({ username: 'draft-name' }) }))
  w.unmount()
})
it.each([401,403,428])('invalidates identity on an unstructured or forbidden %s result', async status => {
  mocks.write.mockRejectedValueOnce({ response: { status } })
  const w = mountEditor(true); await flushPromises(); await w.find('form').trigger('submit'); await flushPromises()
  expect(w.find('form').exists()).toBe(false); w.unmount()
})

})
