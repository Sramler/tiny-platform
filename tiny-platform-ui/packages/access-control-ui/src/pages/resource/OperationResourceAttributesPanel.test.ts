import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import Panel from './OperationResourceAttributesPanel.vue'
import HttpPanel from './HttpResourceAttributesPanel.vue'
import type { OperationResourceAttributes } from '../../api/carrier'

const operation: OperationResourceAttributes = {
  status: 'REGISTERED', executionPoint: 'permission.detail', action: 'access:permission:read',
  resourceType: 'permission', coverage: 'DIRECT_ENTRY_ONLY', attributes: [
    { namespace: 'RESOURCE', name: 'permissionEnabled', type: 'FLAG' },
    { namespace: 'ENVIRONMENT', name: 'trustedOriginalVerificationEpochSecond', type: 'INTEGER' },
  ],
}

it('renders the canonical schema read-only and distinguishes declarations from actual facts and permission', () => {
  const wrapper = mount(Panel, { props: { label: '平台', operation } })
  expect(wrapper.text()).toContain('access:permission:read')
  expect(wrapper.text()).toContain('permissionEnabled')
  expect(wrapper.text()).toContain('布尔')
  expect(wrapper.text()).toContain('整数')
  expect(wrapper.text()).toContain('属性值由服务端取得')
  expect(wrapper.text()).toContain('还会校验目标对象及关联业务')
  expect(wrapper.findAll('input, button, select, textarea')).toHaveLength(0)
})

it('clears previous operation and schema when the entry is unresolved or scope is inapplicable', async () => {
  const wrapper = mount(Panel, { props: { label: '租户', operation } })
  await wrapper.setProps({ operation: { ...operation, status: 'UNREGISTERED', action: null, resourceType: null, attributes: [] } })
  expect(wrapper.text()).toContain('不能据此推定没有权限或二次验证要求')
  expect(wrapper.text()).not.toContain('access:permission:read')
  expect(wrapper.find('table').exists()).toBe(false)
  await wrapper.setProps({ operation: { ...operation, status: 'NOT_APPLICABLE', action: null, resourceType: null, attributes: [] } })
  expect(wrapper.text()).toContain('此作用域不适用')
})

it('shows operation details for a single API variant without inventing the other scope', async () => {
  const attributes = {
    status: 'REGISTERED' as const, bindingId: 'PermissionRead', scope: 'PLATFORM',
    tenantExecutionPoint: 'permission.detail', platformExecutionPoint: 'permission.detail',
    resourceExpression: '{id}', credentialAdmission: 'SCOPE_ONLY', attributesAvailable: true,
    variants: [{ bindingId: 'PermissionRead', method: 'GET', template: '/sys/permissions/{id}', scope: 'PLATFORM',
      tenantExecutionPoint: 'permission.detail', platformExecutionPoint: 'permission.detail',
      resourceExpression: '{id}', credentialAdmission: 'SCOPE_ONLY', platformOperation: operation }],
  }
  const wrapper = mount(HttpPanel, { props: { attributes } })
  expect(wrapper.find('[aria-label="平台业务操作属性"]').text()).toContain('access:permission:read')
  expect(wrapper.find('[aria-label="租户业务操作属性"]').exists()).toBe(false)
  await wrapper.setProps({ attributes: { ...attributes, status: 'AMBIGUOUS' } })
  expect(wrapper.text()).not.toContain('access:permission:read')
})


it('can explicitly render operation attributes without embedding a verification editor', () => {
  const wrapper = mount(Panel, { props: { label: '平台', operation, apiEndpointId: 42, scope: 'PLATFORM', showVerification: false }, global: { stubs: { OperationVerificationEditor: { template: '<button>verification</button>' } } } })
  expect(wrapper.text()).toContain('access:permission:read')
  expect(wrapper.findAll('input, button, select, textarea')).toHaveLength(0)
})
