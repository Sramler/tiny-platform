import { mount } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { expect, it } from 'vitest'
import Fields from './FunctionFieldPermissions.vue'
const Table = defineComponent({ props: ['dataSource', 'columns'], template: '<div><div v-for="record in dataSource"><div v-for="column in columns"><slot name="bodyCell" :record="record" :column="column" /></div></div></div>' })
const Checkbox = defineComponent({ props: ['checked', 'disabled'], emits: ['change'], template: '<input type="checkbox" :checked="checked" :disabled="disabled" @change="$emit(\'change\',$event)" />' })
const Button = defineComponent({ props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' })
const views = {
  a: { roleId: '7', permissionId: 'a', revision: '1', conditionDocument: null, attributes: [], readableFields: ['title', 'amount'], writableFields: ['title'] },
  b: { roleId: '7', permissionId: 'b', revision: '1', conditionDocument: null, attributes: [], readableFields: ['title'], writableFields: [] },
}
it('updates only the supporting actions while retaining the other field selections', async () => {
  const Host = defineComponent({ components: { Fields }, setup() { return { views, drafts: ref({ a: { readable: ['amount'], writable: ['title'] }, b: { readable: [], writable: [] } }) } }, template: '<Fields :permission-ids="[\'a\',\'b\']" :views="views" :drafts="drafts" @change="value => drafts = value" /><output>{{JSON.stringify(drafts)}}</output>' })
  const wrapper = mount(Host, { global: { stubs: { 'a-table': Table, 'a-checkbox': Checkbox, 'a-button': Button } } })
  await wrapper.get('[aria-label="title：读取"]').setValue(true)
  expect(JSON.parse(wrapper.get('output').text())).toEqual({ a: { readable: ['amount', 'title'], writable: ['title'] }, b: { readable: ['title'], writable: [] } })
  await wrapper.get('[aria-label="title：修改"]').setValue(false)
  expect(JSON.parse(wrapper.get('output').text())).toEqual({ a: { readable: ['amount', 'title'], writable: [] }, b: { readable: ['title'], writable: [] } })
  wrapper.unmount()
})
it('does not publish an implicit empty field grant before the user makes a selection', async () => {
  const wrapper = mount(Fields, { props: { permissionIds: ['a', 'b'], views, drafts: {}, disabled: true }, global: { stubs: { 'a-table': Table, 'a-checkbox': Checkbox, 'a-button': Button } } })
  expect(wrapper.emitted('change')).toBeUndefined()
  expect(wrapper.get('button').attributes('disabled')).toBeDefined()
  await wrapper.setProps({ disabled: false }); await wrapper.get('button').trigger('click')
  expect(wrapper.emitted('change')!.at(-1)).toEqual([{ a: { readable: [], writable: [] }, b: { readable: [], writable: [] } }])
  wrapper.unmount()
})
