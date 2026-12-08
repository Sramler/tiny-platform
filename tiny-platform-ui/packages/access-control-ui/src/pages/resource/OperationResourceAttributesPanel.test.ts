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

it('shows the submitted operation’s declared service and distinguishes absent metadata from an empty declaration', async () => {
  const executionPoint = 'demo.usage.native.platform.generate.commit'
  const dependency = { workloadCode: 'demo-generator', displayName: '测试数据生成服务', phase: 'SUBMIT' as const, executionPoint }
  const wrapper = mount(Panel, { props: { label: '平台', operation: { ...operation, executionPoint, workloadDependencies: [dependency] } } })
  const service = () => wrapper.get('[aria-label="后台服务依赖"]')
  expect(service().text()).toContain('测试数据生成服务（demo-generator）')
  expect(service().text()).toContain('提交任务时')
  expect(service().text()).toContain(executionPoint)
  expect(service().find('input, button, select').exists()).toBe(false)
  await wrapper.setProps({ operation: { ...operation, workloadDependencies: [] } })
  expect(service().text()).toBe('此执行点未声明后台服务依赖')
  await wrapper.setProps({ operation })
  expect(service().text()).toBe('后台服务依赖声明未提供')
  await wrapper.setProps({ operation: { ...operation, status: 'UNREGISTERED', workloadDependencies: [dependency] } })
  expect(wrapper.text()).not.toContain('demo-generator')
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

it('shows workload declarations only for the carrier scope on a shared HTTP route', async () => {
  const platformOperation = { ...operation, workloadDependencies: [] }
  const tenantOperation = { ...operation, workloadDependencies: [] }
  const variant = { bindingId: 'shared', method: 'POST', template: '/demo/commit', scope: 'PLATFORM_OR_TENANT',
    platformExecutionPoint: 'platform.commit', tenantExecutionPoint: 'tenant.commit', resourceExpression: 'job',
    credentialAdmission: 'FINAL_PEP', platformOperation, tenantOperation }
  const attributes = { ...variant, status: 'REGISTERED' as const, attributesAvailable: true, variants: [variant] }
  const wrapper = mount(HttpPanel, { props: { attributes, resourceTenantId: null } })
  const showsDeclarations = (scope: string) => wrapper.get(`[aria-label="${scope}业务操作属性"]`).find('[aria-label="后台服务依赖"]').exists()
  expect(showsDeclarations('平台')).toBe(true)
  expect(showsDeclarations('租户')).toBe(false)
  await wrapper.setProps({ resourceTenantId: 3 })
  expect(showsDeclarations('平台')).toBe(false)
  expect(showsDeclarations('租户')).toBe(true)
  await wrapper.setProps({ resourceTenantId: undefined })
  expect(wrapper.find('[aria-label="后台服务依赖"]').exists()).toBe(false)
})
