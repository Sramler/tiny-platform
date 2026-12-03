import { mount } from '@vue/test-utils'
import { defineComponent, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const roleApiMocks = vi.hoisted(() => ({
  getRoleMembers: vi.fn(),
}))

const userApiMocks = vi.hoisted(() => ({
  userList: vi.fn(),
}))

vi.mock('@tiny-platform/access-control-ui/api/role', () => ({
  getRoleMembers: roleApiMocks.getRoleMembers,
  changeRoleMembers: vi.fn(),
}))

vi.mock('@tiny-platform/identity-ui/api/user', () => ({
  userList: userApiMocks.userList,
}))

vi.mock('ant-design-vue', () => ({
  message: { error: vi.fn(), warning: vi.fn() },
}))

const FormStub = defineComponent({
  setup(_, { slots, expose }) {
    expose({ validate: () => Promise.resolve() })
    return () => slots.default?.()
  },
})

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

import RoleForm from '@tiny-platform/access-control-ui/pages/role/RoleForm.vue'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
  await Promise.resolve()
  await nextTick()
}

describe('RoleForm.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    userApiMocks.userList.mockResolvedValue({ records: [{ id: 1, username: 'alice' }], total: 1 })
    roleApiMocks.getRoleMembers.mockResolvedValue([1])
  })

  it('explains empty creation without loading or assigning resources and members', async () => {
    const wrapper = mount(RoleForm, { props: { mode: 'create' }, global: { stubs: {
      'a-form': FormStub, 'a-form-item': PassThrough, 'a-input': PassThrough, 'a-switch': PassThrough,
      'a-alert': { props: ['message'], template: '<p>{{ message }}</p>' }, 'a-button': PassThrough,
    } } })
    expect(wrapper.text()).toContain('新角色不包含展示入口、业务权限或成员')
    expect(userApiMocks.userList).not.toHaveBeenCalled()
    expect(roleApiMocks.getRoleMembers).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('submits role attributes without loading or replacing user bindings', async () => {
    const wrapper = mount(RoleForm, {
      props: {
        mode: 'edit',
        roleData: { id: '9', name: 'Admin', code: 'ROLE_ADMIN' },
      },
      global: {
        stubs: {
          'a-form': FormStub,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-switch': PassThrough,
          'a-button': defineComponent({
            emits: ['click'],
            template: `<button @click="$emit('click')"><slot /></button>`,
          }),
          UserTransfer: PassThrough,
        },
      },
    })
    await flushPromises()

    await wrapper.findAll('button').find((b) => b.text().includes('保存'))!.trigger('click')
    await flushPromises()

    expect(userApiMocks.userList).not.toHaveBeenCalled()
    expect(roleApiMocks.getRoleMembers).not.toHaveBeenCalled()
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('userIds')
    expect(wrapper.emitted('submit')?.[0]?.[0]).not.toHaveProperty('permissionIds')
  })
})

