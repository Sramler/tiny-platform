import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import Antd from 'ant-design-vue'
import { describe, expect, it, vi } from 'vitest'
import JsonParameterEditor from '@tiny-platform/scheduling-ui/components/JsonParameterEditor.vue'

function editor(value: string, schema = '') {
  return mount(defineComponent({
    components: { JsonParameterEditor },
    setup: () => ({ value: ref(value), schema }),
    template: '<a-form :model="{ value }"><a-form-item name="value"><JsonParameterEditor v-model:value="value" :schema="schema" /></a-form-item></a-form><pre data-test="output">{{ value }}</pre>',
  }), { global: { plugins: [Antd] } })
}

describe('JsonParameterEditor real components', () => {
  it('edits a typed field and switches back without stringifying booleans', async () => {
    const errors = vi.spyOn(console, 'error')
    const wrapper = editor('{"flag":false,"n":9007199254740993123}')
    await wrapper.findAll('button').find(b => b.text() === '字段编辑')!.trigger('click')
    await wrapper.get('textarea[aria-label="字段 1 值"]').setValue('true')
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === 'JSON 源码')!.trigger('click')
    const source = (wrapper.get('textarea[aria-label="JSON 参数源码"]').element as HTMLTextAreaElement).value
    expect(JSON.parse(source).flag).toBe(true)
    expect(source).toContain('9007199254740993123')
    expect(errors.mock.calls.flat().join(' ')).not.toContain('FormItem can only collect one field item')
    wrapper.unmount()
    errors.mockRestore()
  })
  it('retains invalid drafts and reports duplicate keys instead of overwriting them', async () => {
    const wrapper = editor('{"a":1,"b":2}')
    await wrapper.findAll('button').find(b => b.text() === '字段编辑')!.trigger('click')
    await wrapper.get('input[aria-label="字段 2 名称"]').setValue('a')
    await flushPromises()
    expect(wrapper.text()).toContain('重复字段')
    expect(wrapper.get('[data-test="output"]').text()).toBe('{"a":1,"b":2}')
    await wrapper.findAll('button').find(b => b.text() === 'JSON 源码')!.trigger('click')
    expect(wrapper.find('input[aria-label="字段 2 名称"]').exists()).toBe(true)
    wrapper.unmount()
  })
  it('shows Schema errors while still allowing editor mode changes', async () => {
    const wrapper = editor('{}', '{"type":"object","required":["message"]}')
    await wrapper.get('textarea').setValue('{"other":1}')
    await flushPromises()
    expect(wrapper.text()).toContain('message')
    await wrapper.findAll('button').find(b => b.text() === '字段编辑')!.trigger('click')
    expect(wrapper.find('input[aria-label="字段 1 名称"]').exists()).toBe(true)
    wrapper.unmount()
  })
})
