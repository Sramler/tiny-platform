import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const identity = vi.hoisted(() => ({ user: null as any }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => identity }))

const profileMocks = vi.hoisted(() => ({ read: vi.fn(), edit: vi.fn() }))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity', async (original) => ({
  ...await original<typeof import('@tiny-platform/identity-ui/api/nativeIdentity')>(), readUserProfile: profileMocks.read, readUserProfileForEdit: profileMocks.edit,
}))

const roleApiMocks = vi.hoisted(() => ({
  getAllRoles: vi.fn(),
}))

const userApiMocks = vi.hoisted(() => ({
  getUserById: vi.fn(),
  getUserRoleAssignments: vi.fn(),
}))

const orgApiMocks = vi.hoisted(() => ({
  getOrgList: vi.fn(),
  listAccountAffiliations: vi.fn(),
}))

vi.mock('@tiny-platform/access-control-ui/api/role', () => ({
  getAllRoles: roleApiMocks.getAllRoles,
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  getUserById: userApiMocks.getUserById,
  getUserRoleAssignments: userApiMocks.getUserRoleAssignments,
}))

vi.mock('@tiny-platform/tenant-ui/api/org', () => ({
  getOrgList: orgApiMocks.getOrgList,
  listAccountAffiliations: orgApiMocks.listAccountAffiliations,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

const FormStub = defineComponent({
  emits: ['finish'],
  template: '<form @submit.prevent="$emit(\'finish\')"><slot /></form>',
})

const InputStub = defineComponent({
  props: {
    value: {
      type: String,
      default: '',
    },
  },
  emits: ['update:value'],
  template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />',
})

const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button type="button" @click="$emit(\'click\')"><slot /></button>',
})

const SwitchStub = defineComponent({
  props: {
    checked: {
      type: Boolean,
      default: false,
    },
  },
  emits: ['update:checked'],
  template: '<input type="checkbox" :checked="checked" @change="$emit(\'update:checked\', $event.target.checked)" />',
})

const SelectStub = defineComponent({
  props: {
    value: {
      type: [Array, Number, String],
      default: undefined,
    },
    options: {
      type: Array,
      default: () => [],
    },
  },
  emits: ['update:value'],
  template: '<div><slot /></div>',
})

import UserForm from '@tiny-platform/identity-ui/pages/user/UserForm.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('UserForm.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    identity.user = ref({ id: '7', activeScopeType: 'TENANT', activeTenantId: '1', activeScopeId: '1', permissionsVersion: 'epoch-1', authorities: ['workforce:organization:list', 'workforce:affiliation:read'] })
    roleApiMocks.getAllRoles.mockResolvedValue([{ id: 1, name: 'Admin', code: 'ROLE_ADMIN' }])
    userApiMocks.getUserById.mockResolvedValue({
      id: '12',
      username: 'alice',
      displayName: 'Alice',
      email: 'alice@example.com',
      phone: '13800000000',
      enabled: true,
      accountNonExpired: true,
      accountNonLocked: true,
      credentialsNonExpired: true,
    })
    profileMocks.edit.mockResolvedValue({ subjectId: '7', scopeType: 'TENANT', tenantId: '1', permissionsVersion: 'epoch-1',
      userId: '12', revision: '4', profile: { displayName: 'Alice', email: 'alice@example.com', phone: '13800000000' } })
    userApiMocks.getUserRoleAssignments.mockResolvedValue([1])
    orgApiMocks.getOrgList.mockResolvedValue([
      {
        id: '10',
        tenantId: 1,
        parentId: null,
        unitType: 'DEPT',
        code: 'ops',
        name: '平台运营部',
        sortOrder: 0,
        status: 'ACTIVE',
        createdAt: '2026-03-01T10:00:00',
        createdBy: 1,
        updatedAt: '2026-03-01T10:00:00',
      },
    ])
    orgApiMocks.listAccountAffiliations.mockResolvedValue([
      {
        id: 1,
        tenantId: 1,
        userId: 12,
        unitId: 10,
        unitCode: 'ops',
        unitName: '平台运营部',
        unitType: 'DEPT',
        administrativePrimary: true,
        status: 'ACTIVE',
        joinedAt: '2026-03-01T10:00:00',
        leftAt: null,
        createdAt: '2026-03-01T10:00:00',
        updatedAt: '2026-03-01T10:00:00',
      },
    ])
  })

  function mountForm(props: Record<string, unknown>) {
    return mount(UserForm, {
      props,
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-form': FormStub,
          'a-form-item': PassThrough,
          'a-input': InputStub,
          'a-switch': SwitchStub,
          'a-button': ButtonStub,
          'a-select': SelectStub,
          RoleTransfer: PassThrough,
        },
      },
    })
  }

  it('reads the edit projection with no detail or affiliation grant and submits its revision', async () => {
    const wrapper = mountForm({
      mode: 'edit',
      userData: { id: '12', username: 'alice', displayName: 'Alice' },
    })

    await flushPromises()
    await flushPromises()

    expect(roleApiMocks.getAllRoles).not.toHaveBeenCalled()
    expect(userApiMocks.getUserRoleAssignments).not.toHaveBeenCalled()
    expect(profileMocks.edit).toHaveBeenCalledWith('12')
    expect(profileMocks.read).not.toHaveBeenCalled()
    expect(userApiMocks.getUserById).not.toHaveBeenCalled()
    expect(orgApiMocks.getOrgList).not.toHaveBeenCalled()
    expect(orgApiMocks.listAccountAffiliations).not.toHaveBeenCalled()

    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(wrapper.emitted('submit')).toBeTruthy()
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('unitIds')
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('primaryUnitId')
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('roleIds')
    expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({
      id: '12', command: { expectedRevision: '4',
        profile: { displayName: 'Alice', email: 'alice@example.com', phone: '13800000000' } },
    })
    expect((wrapper.emitted('submit')?.[0]?.[0] as any).command).not.toHaveProperty('enabled')
    expect((wrapper.emitted('submit')?.[0]?.[0] as any).command).not.toHaveProperty('password')
  })

  it('uses the independent detail grants for viewing and never falls back to the edit projection', async () => {
    profileMocks.read.mockRejectedValueOnce(new Error('没有查看权限'))
    const wrapper = mountForm({ mode: 'view', userData: { id: '12', username: 'alice' } })
    await flushPromises()
    expect(userApiMocks.getUserById).toHaveBeenCalledWith('12')
    expect(profileMocks.read).toHaveBeenCalledWith('12')
    expect(profileMocks.edit).not.toHaveBeenCalled()
    expect(wrapper.find('form').exists()).toBe(false)
  })

  it('keeps unavailable edit fields out of the form and retries the same target', async () => {
    profileMocks.edit.mockRejectedValueOnce(new Error('没有编辑权限'))
    const wrapper = mountForm({ mode: 'edit', userData: { id: '12', displayName: 'stale row' } })
    await flushPromises()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(wrapper.text()).toContain('没有编辑权限')
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(profileMocks.edit).toHaveBeenCalledTimes(2)
    expect(wrapper.find('form').exists()).toBe(true)
  })

  it('keeps a rejected save draft and requires an explicit reload before another submission', async () => {
    const wrapper = mountForm({ mode: 'edit', userData: { id: '12', username: 'alice' } })
    await flushPromises()
    const email = wrapper.findAll('input').find(input => input.element.value === 'alice@example.com')!
    await email.setValue('draft@example.com')
    wrapper.vm.rejectSave(409)
    await nextTick()
    expect(email.element.value).toBe('draft@example.com')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('submit')).toBeUndefined()
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(profileMocks.edit).toHaveBeenCalledTimes(2)
    expect(wrapper.findAll('input').some(input => input.element.value === 'alice@example.com')).toBe(true)
  })

  it('submits contact fields without administrative affiliation mutations in create mode', async () => {
    const wrapper = mountForm({
      mode: 'create',
      userData: {
        username: 'new-user',
        displayName: 'New User',
        email: 'new@example.com',
        phone: '13800000001',
        unitIds: [10],
        primaryUnitId: 10,
      },
    })

    await flushPromises()

    expect(orgApiMocks.getOrgList).toHaveBeenCalledTimes(1)
    expect(userApiMocks.getUserById).not.toHaveBeenCalled()
    expect(userApiMocks.getUserRoleAssignments).not.toHaveBeenCalled()
    expect(orgApiMocks.listAccountAffiliations).not.toHaveBeenCalled()

    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(wrapper.emitted('submit')?.[0]?.[0]).toMatchObject({
      command: { username: 'new-user', profile: { displayName: 'New User', email: 'new@example.com', phone: '13800000001' } },
    })
  })
  it('does not fetch organization choices or replace hidden bindings without the independent list action', async () => {
    identity.user.value.authorities = []
    const wrapper = mountForm({ mode: 'create', userData: { username: 'no-org-reader', unitIds: [10], primaryUnitId: 10 } })
    await flushPromises()
    expect(orgApiMocks.getOrgList).not.toHaveBeenCalled()
    await wrapper.find('form').trigger('submit'); await flushPromises()
    const payload = wrapper.emitted('submit')?.[0]?.[0]
    expect(payload).not.toHaveProperty('unitIds'); expect(payload).not.toHaveProperty('primaryUnitId')
  })

})
