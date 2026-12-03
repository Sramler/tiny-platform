import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ getGrantCondition: vi.fn() }))
vi.mock('@tiny-platform/access-control-ui/api/role', () => api)
import Editor from './GrantAuthorityLimitsEditor.vue'
const Select = defineComponent({ props: ['value', 'options', 'disabled'], emits: ['change', 'update:value'], template: `<select :value="value" :disabled="disabled" @change="$emit('update:value',$event.target.value);$emit('change',$event.target.value)"><option value=""></option><option v-for="item in options" :value="item.value">{{item.label}}</option></select>` })
const Button = defineComponent({ props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' })
const Input = defineComponent({ props: ['value', 'disabled'], emits: ['update:value'], template: '<input :value="value" :disabled="disabled" @input="$emit(\'update:value\',$event.target.value)" />' })
const Box = defineComponent({ template: '<div><slot /></div>' })
const Alert = defineComponent({ props: ['message'], template: '<div role="alert">{{message}}</div>' })
const Table = defineComponent({ props: ['dataSource', 'columns'], template: '<div><div v-for="row in dataSource" :key="row.key || row.name"><div v-for="column in columns"><slot name="bodyCell" :column="column" :record="row" /></div></div></div>' })
const Checkbox = defineComponent({ props: ['checked', 'disabled'], emits: ['change'], template: '<input type="checkbox" :checked="checked" :disabled="disabled" @change="$emit(\'change\',$event)" />' })
const props = { roleId: '9', permissions: [{ id: 1, permissionCode: 'business:item:read', permissionName: '读取条目', enabled: true }] }
const attributes = [{ namespace: 'RESOURCE', name: 'amount', type: 'INTEGER' }]
const view = { roleId: '9', permissionId: '1', revision: 'ABSENT', resourceType: 'item', attributes, readableFields: ['title'], writableFields: ['title'] }
const entry = { action: 'business:item:read', resourceType: 'item', condition: { kind: 'equal', attribute: { namespace: 'RESOURCE', name: 'amount' }, expected: { kind: 'integer', value: '7' } } }
const document = (row: object = entry) => JSON.stringify({ mode: 'BOUNDED', limits: [row] })
const mountEditor = (value?: string) => mount(Editor, { props: { ...props, value }, global: { stubs: { 'a-select': Select, 'a-button': Button, 'a-input': Input, 'a-checkbox': Checkbox, 'a-form-item': Box, 'a-table': Table, 'a-spin': Box, 'a-empty': Box, 'a-alert': Alert } } })
const last = (w: ReturnType<typeof mountEditor>) => JSON.parse(w.emitted('update:value')!.at(-1)![0] as string)
const button = (w: ReturnType<typeof mountEditor>, text: string) => w.findAll('button').find(b => b.text() === text)!
beforeEach(() => { vi.clearAllMocks(); api.getGrantCondition.mockResolvedValue(view) })

it('uses structured conditions without an implicit wide scope or write request', async () => {
  const w = mountEditor(); expect(w.emitted('update:value')).toBeUndefined()
  await w.find('[aria-label="授予上限方式"]').setValue('BOUNDED'); await button(w, '增行').trigger('click')
  await w.find('[aria-label="上限业务操作"]').setValue('business:item:read'); await flushPromises()
  expect(w.find('textarea').exists()).toBe(false)
  expect(last(w).limits[0].condition).toBeNull()
  await w.find('[aria-label="条件类型"]').setValue('constant')
  expect(last(w).limits[0].condition).toEqual({ kind: 'constant', value: false })
  expect(api.getGrantCondition).toHaveBeenCalledWith('9', 1)
  w.unmount()
})
it('loads existing attributes and preserves field ceilings when editing a condition', async () => {
  const w = mountEditor(document({ ...entry, fieldRules: { readable: ['title'], writable: [] } })); await flushPromises()
  expect(w.emitted('update:value')).toBeUndefined()
  expect(w.get<HTMLInputElement>('[aria-label="条件值"]').element.value).toBe('7')
  await w.find('[aria-label="条件值"]').setValue('8')
  expect(last(w).limits[0].fieldRules).toEqual({ readable: ['title'], writable: [] })
  await w.find('[aria-label="title：修改"]').setValue(true)
  expect(last(w).limits[0].fieldRules.writable).toEqual(['title'])
  w.unmount()
})
it('preserves a bounded draft across mode changes', async () => {
  const w = mountEditor(document()); await flushPromises()
  await w.find('[aria-label="条件值"]').setValue('8')
  await w.find('[aria-label="授予上限方式"]').setValue('UNRESTRICTED'); expect(w.find('[aria-label="条件值"]').exists()).toBe(false)
  await w.find('[aria-label="授予上限方式"]').setValue('BOUNDED')
  expect(w.get<HTMLInputElement>('[aria-label="条件值"]').element.value).toBe('8')
  expect(last(w).limits[0].condition.expected.value).toBe('8')
  w.unmount()
})
it('invalid partial input cannot emit the previous valid ceiling', async () => {
  const w = mountEditor(document()); await flushPromises()
  await w.find('[aria-label="条件值"]').setValue('-')
  expect(last(w).limits[0].condition).toBeNull()
  expect(w.get<HTMLInputElement>('[aria-label="条件值"]').element.value).toBe('-')
  expect(w.emitted('validity')!.at(-1)).toEqual([false])
  w.unmount()
})
it('retains existing configuration after a metadata failure and retries without submitting', async () => {
  api.getGrantCondition.mockRejectedValueOnce(new Error('unavailable'))
  const w = mountEditor(document()); await flushPromises()
  expect(w.emitted('validity')!.at(-1)).toEqual([false])
  expect(w.text()).toContain('原条件已保留')
  await button(w, '重新读取属性').trigger('click'); await flushPromises()
  expect(w.get<HTMLInputElement>('[aria-label="条件值"]').element.value).toBe('7')
  expect(w.emitted('validity')!.at(-1)).toEqual([true])
  expect(w.emitted('update:value')).toBeUndefined()
  w.unmount()
})
it('discards stale target metadata after role changes', async () => {
  let resolve!: (value: unknown) => void
  api.getGrantCondition.mockImplementationOnce(() => new Promise(r => { resolve = r }))
  const w = mountEditor(document()); await w.setProps({ roleId: '10', value: undefined })
  resolve(view); await flushPromises()
  expect(w.find('[aria-label="条件值"]').exists()).toBe(false)
  expect(w.emitted('update:value')).toBeUndefined()
  w.unmount()
})
it('does not reinterpret a saved ceiling when its registered object type has changed', async () => {
  api.getGrantCondition.mockResolvedValueOnce({ ...view, resourceType: 'different' })
  const w = mountEditor(document()); await flushPromises()
  expect(w.emitted('validity')!.at(-1)).toEqual([false])
  expect(w.find('[aria-label="条件值"]').exists()).toBe(false)
  expect(w.emitted('update:value')).toBeUndefined()
  w.unmount()
})
