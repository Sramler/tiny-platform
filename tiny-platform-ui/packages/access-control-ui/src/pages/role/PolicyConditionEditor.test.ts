import { mount, flushPromises } from '@vue/test-utils'
import { Select, Input } from 'ant-design-vue'
import { describe, expect, it } from 'vitest'
import PolicyConditionEditor from './PolicyConditionEditor.vue'
const attributes = [{ namespace: 'RESOURCE' as const, name: 'amount', type: 'INTEGER' as const }, { namespace: 'RESOURCE' as const, name: 'active', type: 'FLAG' as const }]
describe('condition component interactions', () => {
  it('restores a local incomplete draft after remount without making it a saveable condition', async () => {
    const initial = '{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"amount"},"expected":{"kind":"integer","value":"1"}}'
    const first = mount(PolicyConditionEditor, { props: { modelValue: initial, attributes } })
    await first.get('input[aria-label="条件值"]').setValue('-')
    const draftValue = first.emitted('draft-change')!.at(-1)![0] as string
    expect(first.emitted('update:modelValue')!.at(-1)).toEqual([''])
    first.unmount()
    const restored = mount(PolicyConditionEditor, { props: { modelValue: '', draftValue, attributes } })
    expect(restored.get<HTMLInputElement>('input[aria-label="条件值"]').element.value).toBe('-')
    expect(restored.emitted('validity')!.at(-1)).toEqual([false])
    expect(restored.emitted('update:modelValue')).toBeUndefined()
    await restored.get('input[aria-label="条件值"]').setValue('8')
    expect(JSON.parse(restored.emitted('update:modelValue')!.at(-1)![0] as string).expected.value).toBe('8')
    restored.unmount()
  })
  it('invalidates the saveable model when a restored raw draft loses its trusted attribute', async () => {
    const value = '{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"amount"},"expected":{"kind":"integer","value":"1"}}'
    const wrapper = mount(PolicyConditionEditor, { props: { modelValue: value, draftValue: value, attributes } })
    await wrapper.setProps({ attributes: [] })
    expect(wrapper.emitted('validity')!.at(-1)).toEqual([false])
    expect(wrapper.emitted('update:modelValue')!.at(-1)).toEqual([''])
    wrapper.unmount()
  })
  it('keeps environment facts behind advanced conditions without rewriting existing policies', async()=>{
    const catalog=[...attributes,{namespace:'ENVIRONMENT' as const,name:'trustedTotpRecency',type:'TEXT' as const}]
    const wrapper=mount(PolicyConditionEditor,{props:{modelValue:'',attributes:catalog,dataScope:true}})
    const choices=()=>wrapper.findAllComponents(Select).find(item=>item.attributes('aria-label')==='条件属性')!.props('options')
    expect(choices()!.some((item:any)=>item.value.startsWith('ENVIRONMENT.'))).toBe(false)
    await wrapper.find('input[aria-label="显示高级条件"]').setValue(true)
    expect(choices()!.some((item:any)=>item.value.startsWith('ENVIRONMENT.'))).toBe(true)
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    const existing=JSON.stringify({kind:'equal',attribute:{namespace:'ENVIRONMENT',name:'trustedTotpRecency'},expected:{kind:'text',value:'RECENT'}})
    await wrapper.setProps({modelValue:existing})
    expect(wrapper.find('input').attributes('disabled')).toBeDefined()
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    wrapper.unmount()
  })
  it('uses string select values while emitting real Boolean policy facts', async () => {
    const wrapper = mount(PolicyConditionEditor, { props: { modelValue: '{"kind":"constant","value":false}', attributes } })
    const select = wrapper.findAllComponents(Select).find(item => item.attributes('aria-label') === '固定范围')!
    expect(select.props('value')).toBe('false')
    select.vm.$emit('update:value', 'true'); await flushPromises()
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual(['{"kind":"constant","value":true}'])
    wrapper.unmount()
  })
  it('revalidates a same-value emitted draft when trusted attributes change', async () => {
    const initial = '{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"amount"},"expected":{"kind":"integer","value":"1"}}'
    const wrapper = mount(PolicyConditionEditor, { props: { modelValue: initial, attributes } })
    wrapper.findComponent(Input).vm.$emit('update:value', '2'); await flushPromises()
    const value = wrapper.emitted('update:modelValue')!.at(-1)![0] as string
    await wrapper.setProps({ modelValue: value }); await wrapper.setProps({ attributes: [] }); await flushPromises()
    expect(wrapper.emitted('validity')?.at(-1)).toEqual([false])
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([''])
    wrapper.unmount()
  })
  it('retains partial input but reports invalid rather than emitting an old valid rule', async () => {
    const wrapper = mount(PolicyConditionEditor, { props: { modelValue: '{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"amount"},"expected":{"kind":"integer","value":"1"}}', attributes } })
    wrapper.findComponent(Input).vm.$emit('update:value', '-'); await flushPromises()
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([''])
    expect(wrapper.findComponent(Input).props('value')).toBe('-')
    wrapper.unmount()
  })
})
