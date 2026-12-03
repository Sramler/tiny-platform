import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import type { CarrierItem } from '../../api/carrier'
const user = ref({ activeScopeType: 'PLATFORM' })
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user }) }))
const guard = vi.hoisted(() => ({ confirmVerificationDraftLeaveInApp: vi.fn(async () => true) }))
vi.mock('../../composables/operationVerificationDraftLeave', () => guard)
import Panel from './HttpOperationVerificationPanel.vue'
function endpoint(actions = ['one', 'one', 'two']): CarrierItem {
  return { id: 42, kind: 'API_ENDPOINT', tenantId: null, name: 'endpoint', title: '接口', enabled: true, method: 'POST', uri: '/items', httpResource: {
    status: 'REGISTERED', attributesAvailable: true, bindingId: null, scope: null, tenantExecutionPoint: null, platformExecutionPoint: null, resourceExpression: null, credentialAdmission: null,
    variants: actions.map(action => ({ bindingId: action, method: 'POST', template: '/items', scope: 'PLATFORM_OR_TENANT', tenantExecutionPoint: action, platformExecutionPoint: action, resourceExpression: 'query', credentialAdmission: 'FINAL_PEP',
      tenantOperation: { status: 'REGISTERED', executionPoint: action, action: `tenant:${action}`, resourceType: 'item', coverage: 'DIRECT_ENTRY_ONLY', attributes: [] },
      platformOperation: { status: 'REGISTERED', executionPoint: action, action: `platform:${action}`, resourceType: 'item', coverage: 'DIRECT_ENTRY_ONLY', attributes: [] },
    })),
  } }
}
function panel(value = endpoint()) { return mount(Panel, { props: { endpoint: value }, global: { stubs: { OperationVerificationEditor: { props: ['action', 'scope', 'autoLoad'], template: '<div data-editor>{{ action }} / {{ scope }} / {{ autoLoad }}</div>' } } } }) }
beforeEach(() => { user.value = { activeScopeType: 'PLATFORM' }; guard.confirmVerificationDraftLeaveInApp.mockResolvedValue(true) })
it('deduplicates current scope actions and auto-loads only the selected operation', async () => {
  const wrapper = panel()
  expect(wrapper.findAll('option')).toHaveLength(2); expect(wrapper.findAll('[data-editor]')).toHaveLength(1)
  expect(wrapper.get('[data-editor]').text()).toBe('platform:one / PLATFORM / true')
  expect(wrapper.text()).toContain('所有关联该动作的按钮和接口共享')
  await wrapper.get('select').setValue('platform:two'); await flushPromises(); expect(wrapper.get('[data-editor]').text()).toContain('platform:two')
  user.value = { activeScopeType: 'TENANT' }; await wrapper.vm.$nextTick()
  expect(wrapper.get('[data-editor]').text()).toContain('tenant:one / TENANT')
})
it('cancelled action change preserves the original editor', async () => {
  const wrapper = panel(); guard.confirmVerificationDraftLeaveInApp.mockResolvedValue(false)
  await wrapper.get('select').setValue('platform:two')
  expect(wrapper.get('[data-editor]').text()).toContain('platform:one')
  expect((wrapper.get('select').element as HTMLSelectElement).value).toBe('platform:one')
})
it('does not infer configurable actions for ambiguous attributes', () => {
  const value = endpoint(); value.httpResource!.status = 'AMBIGUOUS'; const wrapper = panel(value)
  expect(wrapper.find('[data-editor]').exists()).toBe(false); expect(wrapper.text()).toContain('没有当前作用域可配置')
})

it('does not apply an old action confirmation after target or identity changes', async () => {
  let resolve!: (value: boolean) => void
  const wrapper = panel()
  guard.confirmVerificationDraftLeaveInApp.mockImplementationOnce(() => new Promise<boolean>(done => { resolve = done }))
  await wrapper.get('select').setValue('platform:two')
  const replacement = endpoint(); replacement.id = 43
  await wrapper.setProps({ endpoint: replacement }); await wrapper.setProps({ endpoint: endpoint() }); resolve(true); await flushPromises()
  expect(wrapper.get('[data-editor]').text()).toContain('platform:one')
  guard.confirmVerificationDraftLeaveInApp.mockImplementationOnce(() => new Promise<boolean>(done => { resolve = done }))
  await wrapper.get('select').setValue('platform:two')
  user.value = { activeScopeType: 'TENANT' }; await flushPromises(); resolve(true); await flushPromises()
  expect(wrapper.get('[data-editor]').text()).toContain('tenant:one / TENANT')
  wrapper.unmount()
})

it('keeps each deployed command configurable without showing a false default action', async () => {
 const value=endpoint(['pause','resume']);const variants=value.httpResource!.variants!
 const base=variants[0]!
 value.httpResource!.variants=[{...base,tenantOperation:null,platformOperation:null,tenantExecutionPoint:null,platformExecutionPoint:null,executionCommands:variants.map((row,i)=>({commandKey:i?'RESUME':'PAUSE',tenantOperation:row.tenantOperation,platformOperation:row.platformOperation}))}]
 const wrapper=panel(value);expect(wrapper.findAll('option')).toHaveLength(2)
 expect(wrapper.get('[data-editor]').text()).toContain('platform:pause')
 await wrapper.get('select').setValue('platform:resume');await flushPromises()
 expect(wrapper.get('[data-editor]').text()).toContain('platform:resume')
 user.value={activeScopeType:'TENANT'};await flushPromises()
 expect(wrapper.findAll('option').map(option=>option.element.value)).toEqual(['tenant:pause','tenant:resume'])
 wrapper.unmount()
})
