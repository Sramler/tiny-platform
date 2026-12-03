import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, nextTick } from 'vue'

const roleMocks = vi.hoisted(() => ({
  getAllRoles: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  changeRolePermissions: vi.fn(),
  writeGrantConditions: vi.fn(),
  getGrantCondition: vi.fn(),
}))

const tenantMocks = vi.hoisted(() => ({
  tenantList: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  token: 'platform-token',
}))

vi.mock('@tiny-platform/access-control-ui/api/role', () => ({
  getAllRoles: roleMocks.getAllRoles,
  createRole: roleMocks.createRole,
  updateRole: roleMocks.updateRole,
  deleteRole: roleMocks.deleteRole,
  changeRolePermissions: roleMocks.changeRolePermissions,
  writeGrantConditions: roleMocks.writeGrantConditions,
  getGrantCondition: roleMocks.getGrantCondition,
}))

vi.mock('@tiny-platform/tenant-ui/api/tenant', () => ({
  tenantList: tenantMocks.tenantList,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/navigation', () => ({
  default: {
    push: vi.fn(),
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: { get value() { return { activeScopeType: authMocks.token === 'platform-token' ? 'PLATFORM' : 'TENANT' } } },
  }),
}))

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const TableColumnStub = defineComponent({ template: '<div />' })

import TemplateRoles from '@tiny-platform/access-control-ui/pages/platform/template-roles/TemplateRoles.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('TemplateRoles.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authMocks.token = 'platform-token'
    roleMocks.getAllRoles.mockResolvedValue([{ id: 1, name: '平台管理员模板', code: 'ROLE_PLATFORM_ADMIN', enabled: true }])
    tenantMocks.tenantList.mockResolvedValue({
      content: [{ id: 1, code: 'tenant-a' }],
    })
  })

  it('loads template roles and renders governance hints', async () => {
    const wrapper = mount(TemplateRoles, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-table': PassThrough,
          'a-table-column': TableColumnStub,
          'a-button': PassThrough,
          'a-space': PassThrough,
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-switch': PassThrough,
          ResourceTransfer: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(roleMocks.getAllRoles).toHaveBeenCalled()
    expect(tenantMocks.tenantList).toHaveBeenCalled()
    expect(wrapper.text()).toContain('新建平台角色')
    expect(wrapper.text()).toContain('当前已加载租户样本数')
    expect(wrapper.text()).not.toContain('潜在派生租户')
    expect(wrapper.text()).toContain('平台角色可作为租户初始化来源')
    expect(wrapper.text()).toContain('/platform/users')
    expect(wrapper.text()).toContain('/platform/template-roles')
  })

  it('persists permission binding payload on submit', async () => {
    const wrapper = mount(TemplateRoles, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-table': PassThrough,
          'a-table-column': TableColumnStub,
          'a-button': PassThrough,
          'a-space': PassThrough,
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-switch': PassThrough,
          ResourceTransfer: PassThrough,
        },
      },
    })
    await flushPromises()
    await (wrapper.vm.$ as any).setupState.onPermissionSaved({ commandId: 'a0000000-0000-0000-0000-000000000001', additions: [{ permissionId: '11', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }], removePermissionIds: [] })

    expect(roleMocks.writeGrantConditions).toHaveBeenCalledWith(1, { commandId: 'a0000000-0000-0000-0000-000000000001', additions: [{ permissionId: '11', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }], removePermissionIds: [] })
  })

  it('does not load platform data under tenant scope', async () => {
    authMocks.token = 'tenant-token'
    const wrapper = mount(TemplateRoles, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-table': PassThrough,
          'a-table-column': TableColumnStub,
          'a-button': PassThrough,
          'a-space': PassThrough,
          'a-tag': PassThrough,
          'a-modal': PassThrough,
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-switch': PassThrough,
          ResourceTransfer: PassThrough,
        },
      },
    })
    await flushPromises()

    expect(roleMocks.getAllRoles).not.toHaveBeenCalled()
    expect(tenantMocks.tenantList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('当前会话不是 PLATFORM 作用域')
  })
})
