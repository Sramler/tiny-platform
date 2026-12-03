import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { describe, expect, it } from 'vitest'
import RoleTransfer from '@tiny-platform/identity-ui/pages/user/RoleTransfer.vue'

function editor() {
  // A real controlled parent is essential: standalone stubs hid the recursive cloning watches.
  const Parent = defineComponent({
    components: { RoleTransfer },
    setup() {
      return { selected: ref(['assignment:1']), submitted: ref<string[]>([]), open: ref(true),
        rows: [{ key: 'assignment:1', name: 'Old', code: 'ACTIVE' }, { key: 'role:2', name: 'New', code: '新增' }] }
    },
    template: `<RoleTransfer v-model="selected" v-model:open="open" :all-roles="rows" @submit="submitted = $event" />
      <output class="draft">{{ selected.join(',') }}</output><output class="submitted">{{ submitted.join(',') }}</output>`,
  })
  return mount(Parent, { global: { stubs: {
    'a-modal': { props: ['open', 'title'], emits: ['ok', 'cancel', 'update:open'], template: `<div><button class="ok" @click="$emit('ok')">ok</button><slot /></div>` },
    'a-transfer': { props: ['targetKeys', 'dataSource'], emits: ['update:targetKeys'], template: `<div><button class="select-two" @click="$emit('update:targetKeys',['role:2'])">select</button></div>` },
    'a-input-search': true,
  } } })
}
describe('RoleTransfer.vue', () => {
  it('retains mixed selection through parent feedback and submits only on manual confirmation', async () => {
    const wrapper = editor()
    await wrapper.find('button.select-two').trigger('click'); await flushPromises()
    expect(wrapper.find('.draft').text()).toBe('role:2')
    expect(wrapper.find('.submitted').text()).toBe('')
    expect(wrapper.findComponent(RoleTransfer).emitted('update:modelValue')).toHaveLength(1)
    await wrapper.find('button.ok').trigger('click')
    expect(wrapper.find('.submitted').text()).toBe('role:2')
    expect(wrapper.findComponent(RoleTransfer).emitted('update:open')).toBeUndefined()
    wrapper.unmount()
  })
})
