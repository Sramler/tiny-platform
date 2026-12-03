import { mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { ref } from 'vue'
const authUser = ref({ activeScopeType: 'PLATFORM' })
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: authUser }) }))
beforeEach(() => { authUser.value = { activeScopeType: 'PLATFORM' } })
import Panel from './HttpResourceAttributesPanel.vue'
it('shows code constraints without granting access or inventing risk and TOTP policy', () => {
  const wrapper = mount(Panel, { props: { attributes: { status: 'REGISTERED', bindingId: 'users', scope: 'PLATFORM', tenantExecutionPoint: null, platformExecutionPoint: 'users.read', resourceExpression: '{id}', credentialAdmission: 'FINAL_PEP', attributesAvailable: true } } })
  expect(wrapper.text()).toContain('users.read'); expect(wrapper.text()).toContain('最终业务检查点')
  expect(wrapper.text()).toContain('不代表当前用户已有业务权限'); expect(wrapper.find('input').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('TOTP'); expect(wrapper.text()).not.toContain('低风险')
})
it('distinguishes unregistered, ambiguous and registered without structured attributes', async () => {
  const attributes = { status: 'UNREGISTERED' as const, bindingId: null, scope: null, tenantExecutionPoint: null, platformExecutionPoint: null, resourceExpression: null, credentialAdmission: null, attributesAvailable: false }
  const wrapper = mount(Panel, { props: { attributes } })
  expect(wrapper.text()).toContain('未匹配资源登记')
  await wrapper.setProps({ attributes: { ...attributes, status: 'AMBIGUOUS' } }); expect(wrapper.text()).toContain('声明存在歧义')
  await wrapper.setProps({ attributes: { ...attributes, status: 'REGISTERED', bindingId: 'custom' } }); expect(wrapper.text()).toContain('不能据此推定没有安全限制')
})
it('shows distinct legal branches instead of treating one controller as an ambiguous operation', () => {
  const variants = ['preview', 'execute'].map(operation => ({ bindingId: 'flow', method: 'POST', template: `/flow/${operation}`, scope: 'PLATFORM', tenantExecutionPoint: `flow.${operation}`, platformExecutionPoint: `flow.${operation}`, resourceExpression: 'query', credentialAdmission: 'FINAL_PEP' }))
  const wrapper = mount(Panel, { props: { attributes: { status: 'REGISTERED', bindingId: null, scope: null, tenantExecutionPoint: null, platformExecutionPoint: null, resourceExpression: null, credentialAdmission: null, attributesAvailable: true, variants } } })
  expect(wrapper.text()).toContain('/flow/preview'); expect(wrapper.text()).toContain('/flow/execute'); expect(wrapper.text()).not.toContain('声明存在歧义')
})


it('keeps endpoint details entirely readonly even when a configurable operation is registered', () => {
  const wrapper = mount(Panel, { props: { endpoint: { id: 42, kind: 'API_ENDPOINT', tenantId: null, name: 'endpoint', title: '接口', enabled: true, method: 'GET', uri: '/sys/api-endpoints' }, attributes: { status: 'REGISTERED', bindingId: null, scope: null, tenantExecutionPoint: null, platformExecutionPoint: null, resourceExpression: null, credentialAdmission: null, attributesAvailable: true, variants: [] } } })
  expect(wrapper.text()).toContain('endpoint')
  expect(wrapper.find('[aria-label="二次验证配置表单"]').exists()).toBe(false)
  expect(wrapper.findAll('input, button, select, textarea')).toHaveLength(0)
})

it('does not expose another scope verification form or infer a configurable operation', () => {
  const operation = { status: 'REGISTERED' as const, executionPoint: 'read', action: 'tenant:read', resourceType: 'item', coverage: 'DIRECT_ENTRY_ONLY' as const, attributes: [] }
  const wrapper = mount(Panel, { props: { attributes: { status: 'REGISTERED', bindingId: 'tenant', scope: 'TENANT', tenantExecutionPoint: 'read', platformExecutionPoint: null, resourceExpression: '{id}', credentialAdmission: 'FINAL_PEP', attributesAvailable: true, variants: [{ bindingId: 'tenant', method: 'GET', template: '/items/{id}', scope: 'TENANT', tenantExecutionPoint: 'read', platformExecutionPoint: '', resourceExpression: '{id}', credentialAdmission: 'FINAL_PEP', tenantOperation: operation }] } } })
  expect(wrapper.find('[aria-label="租户业务操作属性"]').exists()).toBe(true)
  expect(wrapper.find('[aria-label="二次验证配置表单"]').exists()).toBe(false)
  expect(wrapper.findAll('input, button, select, textarea')).toHaveLength(0)
})
