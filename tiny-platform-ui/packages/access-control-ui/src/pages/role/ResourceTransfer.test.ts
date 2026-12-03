import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, reactive, toRefs } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ confirm: vi.fn(), save: vi.fn(), load: vi.fn() }))
vi.mock('ant-design-vue', () => ({ Modal: { confirm: mocks.confirm } }))
import ResourceTransfer from './ResourceTransfer.vue'
const state = reactive({ loading: false, saving: false, changed: true, refreshing: false, snapshot: {}, saveReady: true, saveBlockedReason: '', editorEpoch: 0 })
const Editor = defineComponent({ props: ['section'], setup(_, { expose }) { expose({ ...toRefs(state), save: mocks.save, load: mocks.load }); return {} }, template: '<div data-editor />' })
const Drawer = defineComponent({ props: ['closable'], emits: ['close'], template: '<div><button data-close :disabled="!closable" @click="$emit(\'close\')">关闭</button><slot/><slot name="footer"/></div>' })
const create = () => mount(ResourceTransfer, { props: { open: true, roleId: 9 }, global: { stubs: { NavigationGrantEditor: Editor, 'a-drawer': Drawer, 'a-button': { template: '<button><slot/></button>' }, 'a-space': { template: '<div><slot/></div>' }, 'a-radio-group': { props:['value'], emits:['update:value'], template: `<div><button v-for="item in ['navigation','data']" :key="item" @click="$emit('update:value', item)">{{item}}</button></div>` }, 'a-radio-button': { template: '<span><slot/></span>' } } } })
beforeEach(() => { vi.clearAllMocks(); state.changed = true; state.saving = false; state.saveReady = true; state.saveBlockedReason = '' })
describe('unified role authorization drawer', () => {
  it('keeps one editor and one save command across all views', async () => {
    const wrapper = create(); await flushPromises()
    for (const section of ['navigation', 'data']) {
      await wrapper.findAll('button').find(button => button.text() === section)!.trigger('click')
      await flushPromises()
      expect(wrapper.findAll('[data-editor]')).toHaveLength(1)
      await wrapper.findAll('button').find(b => b.text() === '保存本次授权')!.trigger('click')
    }
    expect(mocks.save).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('submit')).toBeUndefined()
  })
  it('requires explicit discard before closing or reloading the shared draft', async () => {
    const wrapper = create(); await wrapper.get('[data-close]').trigger('click')
    expect(wrapper.emitted('update:open')).toBeUndefined()
    expect(mocks.confirm).toHaveBeenCalledTimes(1)
    await mocks.confirm.mock.calls[0]![0].onOk()
    expect(wrapper.emitted('update:open')).toEqual([[false]])
    await wrapper.findAll('button').find(b => b.text() === '重新读取')!.trigger('click')
    expect(mocks.load).not.toHaveBeenCalled()
    await mocks.confirm.mock.calls[1]![0].onOk()
    expect(mocks.load).toHaveBeenCalledOnce()
  })
  it('blocks close and reload while any unified save is running', async () => {
    state.saving = true
    const wrapper = create(); await flushPromises()
    expect(wrapper.get('[data-close]').attributes('disabled')).toBeDefined()
    await wrapper.findAll('button').find(button => button.text() === '重新读取')!.trigger('click')
    expect(mocks.confirm).not.toHaveBeenCalled(); expect(mocks.load).not.toHaveBeenCalled()
  })
  it('does not apply a discard confirmation to a different role or a later editor state', async () => {
    const wrapper = create(); await flushPromises()
    await wrapper.get('[data-close]').trigger('click')
    const close = mocks.confirm.mock.calls[0]![0]
    await wrapper.setProps({ roleId: 10 })
    await close.onOk()
    expect(wrapper.emitted('update:open')).toBeUndefined()
    await wrapper.findAll('button').find(button => button.text() === '重新读取')!.trigger('click')
    const reload = mocks.confirm.mock.calls[1]![0]
    state.editorEpoch++
    await reload.onOk()
    expect(mocks.load).not.toHaveBeenCalled()
  })
  it('disables the footer save with the editor reason until its draft is ready', async () => {
    state.saveReady = false; state.saveBlockedReason = '请完成授予上限的业务操作、范围及字段配置，属性读取失败时不能保存。'
    const wrapper = create(); await flushPromises()
    const button = wrapper.findAll('button').find(b => b.text() === '保存本次授权')!
    expect(button.attributes('disabled')).toBeDefined()
    expect(wrapper.get('[role="status"]').text()).toBe(state.saveBlockedReason)
    await button.trigger('click'); expect(mocks.save).not.toHaveBeenCalled()
    state.saveReady = true; state.saveBlockedReason = ''; await flushPromises()
    expect(button.attributes('disabled')).toBeUndefined()
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    await button.trigger('click'); expect(mocks.save).toHaveBeenCalledOnce()
    wrapper.unmount()
  })
})
