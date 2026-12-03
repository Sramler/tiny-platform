import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ user: null as any, read: vi.fn(), remove: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('ant-design-vue', () => ({ message: { error: vi.fn(), success: vi.fn(), info: vi.fn() } }))
vi.mock('../usePlatformUserPresentation', () => ({ usePlatformUserPresentation: () => ({ visible: () => true }) }))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async original => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(),
  readGlobalIdentity: mocks.read, deleteGlobalIdentity: mocks.remove,
}))
import DeleteAccount from './GlobalIdentityDelete.vue'
const Box = defineComponent({ template: '<div><slot /></div>' })
const Input = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
const Button = defineComponent({ props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' })
const view = { subjectId: '7', scopeType: 'PLATFORM', permissionsVersion: 'v1', userId: '12', revision: '9', builtin: false, deleted: false, definition: { username: 'alice' } }
const create = () => mount(DeleteAccount, { props: { userId: '12' }, global: { stubs: { 'a-card': Box, 'a-alert': Box, 'a-input': Input, 'a-button': Button } } })
describe('unified account deletion', () => {
  beforeEach(() => { vi.clearAllMocks(); mocks.user = ref({ id: '7', activeScopeType: 'PLATFORM', permissionsVersion: 'v1' }); mocks.read.mockResolvedValue({ ...view }); mocks.remove.mockResolvedValue({ ...view, deleted: true }) })
  it('requires exact target confirmation and sends only the read revision', async () => {
    const w = create(); await w.find('button').trigger('click'); await flushPromises()
    expect(w.findAll('button')[1].element.disabled).toBe(true)
    await w.find('input').setValue('alice'); await w.findAll('button')[1].trigger('click'); await flushPromises()
    expect(mocks.remove).toHaveBeenCalledWith('12', { commandId: expect.any(String), expectedRevision: '9' })
    expect(w.emitted('deleted')).toHaveLength(1)
  })
  it('rejects builtin accounts and never sends deletion', async () => {
    mocks.read.mockResolvedValue({ ...view, builtin: true }); const w = create()
    await w.find('button').trigger('click'); await flushPromises()
    expect(w.find('input').exists()).toBe(false); expect(mocks.remove).not.toHaveBeenCalled()
  })
  it('drops confirmation when identity or permission version changes', async () => {
    const w = create(); await w.find('button').trigger('click'); await flushPromises()
    await w.find('input').setValue('alice'); mocks.user.value.permissionsVersion = 'v2'; await flushPromises()
    expect(w.find('input').exists()).toBe(false); expect(mocks.remove).not.toHaveBeenCalled()
  })
  it('does not read or delete the current actor', async () => {
    mocks.user.value.id = '12'; const w = create(); await w.find('button').trigger('click'); await flushPromises()
    expect(mocks.read).not.toHaveBeenCalled(); expect(mocks.remove).not.toHaveBeenCalled()
  })

it('keeps exact deletion target and confirmation for structured428 without replay or MFA navigation', async () => {
  mocks.remove.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:identity:delete'}}})
  const w=create(); await w.find('button').trigger('click'); await flushPromises()
  await w.find('input').setValue('alice'); await w.findAll('button')[1].trigger('click'); await flushPromises()
  expect((w.find('input').element as HTMLInputElement).value).toBe('alice')
  expect(w.text()).not.toContain('完成近期两步验证'); expect(mocks.remove).toHaveBeenCalledTimes(1)
  await w.findAll('button')[1].trigger('click'); await flushPromises()
  expect(mocks.remove).toHaveBeenLastCalledWith('12',expect.objectContaining({expectedRevision:'9'}))
  expect(w.emitted('deleted')).toHaveLength(1); w.unmount()
})
it.each([401,403,428])('clears deletion confirmation after nonchallenge %s',async status=>{
  mocks.remove.mockRejectedValueOnce({response:{status}})
  const w=create(); await w.find('button').trigger('click'); await flushPromises()
  await w.find('input').setValue('alice'); await w.findAll('button')[1].trigger('click'); await flushPromises()
  expect(w.find('input').exists()).toBe(false); expect(mocks.remove).toHaveBeenCalledTimes(1); w.unmount()
})

})
