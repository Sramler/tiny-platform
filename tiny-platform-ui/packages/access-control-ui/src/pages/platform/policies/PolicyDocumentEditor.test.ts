import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import Editor from './PolicyDocumentEditor.vue'
const definition = { action: 'test:read', resourceType: 'test', tenantTemplateAllowed: false, attributes: [] }
const document = JSON.stringify({ schemaVersion: 2, release: { epoch: 18, policies: Array.from({ length: 12 }, (_, i) => ({ id: `rule-${i}`, action: definition.action, resourceType: 'test', scope: { kind: 'PLATFORM', id: 'platform' }, effect: 'DENY', obligations: [], condition: { kind: 'constant', value: false } })), platformConstraints: [], configurationChanges: { operations: [{ baseRevision: 1, baseDigest: 'op', definitions: [definition], bindings: [] }], baselines: [] } } })
const stubs = {
  'a-tabs': { template: '<div><slot /></div>' }, 'a-tab-pane': true,
  // Simulate the second page; the table callback index is local to the page.
  'a-table': { props: ['dataSource'], template: '<div><slot name="bodyCell" :column="{key: \'operation\'}" :record="dataSource[10]" :index="0" /></div>' },
  'a-button': { props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
  'a-space': { template: '<div><slot /></div>' }, 'a-popconfirm': true,
  'a-drawer': { props: ['open'], template: '<div v-if="open"><slot /><slot name="footer" /></div>' },
  'a-form': { template: '<form><slot /></form>' }, 'a-form-item': { template: '<div><slot /></div>' },
  'a-input': { props: ['value', 'disabled'], emits: ['update:value'], template: '<input :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />' },
  'a-select': true, PolicyConditionEditor: true,
}
it('edits the exact second-page draft row without submitting', async () => {
  const w = mount(Editor, { props: { value: document }, global: { stubs } })
  await w.findAll('button').find(b => b.text() === '编辑')!.trigger('click')
  expect(w.find('input').element.value).toBe('rule-10')
  await w.find('input').setValue('edited-row-10')
  const draft = JSON.parse(w.emitted('update:value')![0][0] as string)
  expect(draft.release.policies[10].id).toBe('edited-row-10')
  expect(draft.release.policies[0].id).toBe('rule-0')
  expect(w.emitted('submit')).toBeUndefined(); w.unmount()
})
it('review mode exposes no mutations', async () => {
  const w = mount(Editor, { props: { value: document, readonly: true }, global: { stubs } })
  expect(w.text()).not.toContain('新增规则')
  await w.findAll('button').find(b => b.text() === '查看')!.trigger('click')
  expect(w.find('input').attributes('disabled')).toBeDefined()
  expect(w.emitted('update:value')).toBeUndefined(); w.unmount()
})
