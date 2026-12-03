import { flushPromises, mount } from '@vue/test-utils'
import { ref } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
import Page from './UiActionFunctionReferences.vue'

const api = vi.hoisted(() => ({ listCarrierPage: vi.fn() }))
const context = ref(1), allowed = ref(true)
vi.mock('../../api/carrier', () => api)
vi.mock('../../composables/useCarrierAuthorization', () => ({
  useCarrierAuthorization: () => ({ context, capture: () => {
    const version = context.value
    return () => allowed.value && context.value === version
  } }),
}))
const stubs = {
  'a-alert': { props: ['message'], template: '<div>{{ message }}<slot name="action" /></div>' },
  'a-button': { template: '<button><slot /></button>' },
  'a-pagination': { emits: ['change'], template: '<button @click="$emit(\'change\',2)">下一页</button>' },
}
const result = (title: string, total = 1) => ({
  content: [{ id: 8, name: 'apply-role', title, pagePath: '/approval' }], totalElements: total,
})
beforeEach(() => { api.listCarrierPage.mockReset(); context.value = 1; allowed.value = true })
it('reads outgoing and incoming links separately, with independent paging', async () => {
  api.listCarrierPage.mockImplementation((_kind, query) => Promise.resolve(
    query.referenceSourceId ? result('发起申请') : result(query.offset ? '第二页入口' : '申请分配角色', 12),
  ))
  const wrapper = mount(Page, { props: { ownerId: 51 }, global: { stubs } })
  await flushPromises()
  const outgoing = wrapper.get('[aria-label="引用的功能"]'), incoming = wrapper.get('[aria-label="引用此功能的入口"]')
  expect(outgoing.text()).toContain('发起申请')
  expect(outgoing.text()).toContain('/approval')
  expect(incoming.text()).toContain('申请分配角色')
  expect(api.listCarrierPage).toHaveBeenCalledWith('UI_ACTION', { referenceSourceId: 51, limit: 10, offset: 0 })
  expect(api.listCarrierPage).toHaveBeenCalledWith('UI_ACTION', { referenceTargetId: 51, limit: 10, offset: 0 })
  await incoming.get('button').trigger('click'); await flushPromises()
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { referenceTargetId: 51, limit: 10, offset: 10 })
  expect(incoming.text()).toContain('第二页入口'); expect(outgoing.text()).toContain('发起申请')
  api.listCarrierPage.mockResolvedValueOnce({ content: [], totalElements: 1 }).mockResolvedValueOnce(result('剩余入口'))
  await incoming.get('button').trigger('click'); await flushPromises()
  expect(incoming.text()).toContain('剩余入口')
  expect(api.listCarrierPage).toHaveBeenLastCalledWith('UI_ACTION', { referenceTargetId: 51, limit: 10, offset: 0 })
  wrapper.unmount()
})
it('clears previous links and drops both late responses when list authority changes', async () => {
  let finish!: (page: ReturnType<typeof result>) => void
  const late = new Promise(resolve => { finish = resolve })
  api.listCarrierPage.mockReturnValueOnce(Promise.resolve(result('原作用域入口'))).mockReturnValue(late)
  const wrapper = mount(Page, { props: { ownerId: 51 }, global: { stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain('原作用域入口')
  await wrapper.setProps({ ownerId: 52 })
  expect(wrapper.text()).not.toContain('原作用域入口')
  allowed.value = false; context.value++
  finish(result('过期响应')); await flushPromises()
  expect(wrapper.text()).not.toContain('过期响应')
  expect(api.listCarrierPage).toHaveBeenCalledTimes(4)
  wrapper.unmount()
})
it('distinguishes unavailable data from a successful empty result and retries only that direction', async () => {
  api.listCarrierPage.mockRejectedValueOnce(new Error('failed')).mockResolvedValue({ content: [], totalElements: 0 })
  const wrapper = mount(Page, { props: { ownerId: 51 }, global: { stubs } })
  await flushPromises()
  const outgoing = wrapper.get('[aria-label="引用的功能"]'), incoming = wrapper.get('[aria-label="引用此功能的入口"]')
  expect(outgoing.text()).toContain('读取失败'); expect(incoming.text()).toContain('暂无可见记录')
  await outgoing.get('button').trigger('click'); await flushPromises()
  expect(outgoing.text()).toContain('暂无可见记录')
  expect(api.listCarrierPage).toHaveBeenCalledTimes(3)
  wrapper.unmount()
})
