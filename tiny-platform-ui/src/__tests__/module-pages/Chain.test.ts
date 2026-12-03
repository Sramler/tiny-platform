import { enableAutoUnmount, mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

enableAutoUnmount(afterEach)

const chainListMock = vi.hoisted(() => vi.fn())
const updateChainMock = vi.hoisted(() => vi.fn())
const createChainMock = vi.hoisted(() => vi.fn())
const routeState = reactive({ query: {} as Record<string, string> })

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  chainList: chainListMock,
  createChain: createChainMock,
  updateChain: updateChainMock,
  deleteChain: vi.fn(),
  getChain: vi.fn(),
  triggerChain: vi.fn(),
  stopChain: vi.fn(),
  retryChain: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  throttle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return {
    ...actual,
    useRoute: () => routeState,
    useRouter: () => ({ push: vi.fn() }),
  }
})

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: { value: { authorities: ['scheduling:console:config', 'scheduling:run:control','scheduling:chain:list','scheduling:chain:read','scheduling:chain:create','scheduling:chain:edit','scheduling:chain:delete','scheduling:chain:activate','scheduling:chain:execute'] } },
  }),
}))

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

import Chain from '@tiny-platform/scheduling-ui/pages/Chain.vue'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('Chain.vue', () => {
  it('keeps selected page reads but hides unselected commands even with business authority', async () => {
    const selected = reactive(new Set<string>())
    configureSchedulingTestHost(() => ({activeScopeType:'TENANT',authorities:['scheduling:chain:create','scheduling:chain:read','scheduling:chain:edit','scheduling:chain:delete','scheduling:chain:execute']}),key => selected.has(key))
    chainListMock.mockResolvedValue({records:[{id:'1',enabled:true,currentVersionId:'2'}],total:1})
    const wrapper=mount(Chain,{global:{stubs:{
      'a-form':PassThrough,'a-form-item':PassThrough,'a-input':true,'a-space':PassThrough,'a-tooltip':PassThrough,
      'a-button':defineComponent({template:'<button><slot /></button>'}),'a-popconfirm':PassThrough,'a-modal':true,'a-pagination':true,
      'a-table':defineComponent({props:['dataSource'],template:'<div v-for="row in dataSource"><slot name="bodyCell" :column="{key: \'action\'}" :record="row" /></div>'})
    }}})
    await flushPromises()
    expect(chainListMock).toHaveBeenCalled()
    for(const text of ['新建','配置','节点编排','执行一次','删除']) expect(wrapper.text()).not.toContain(text)
    selected.add('scheduling-chain-create');await flushPromises()
    expect(wrapper.text()).toContain('新建')
    selected.clear();await flushPromises()
    expect(wrapper.text()).not.toContain('新建')
  })

  it('submits all chain policy fields from the pictured form', async () => {
    const input = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
    const wrapper=mount(Chain,{global:{stubs:{
      'a-form':PassThrough,'a-form-item':PassThrough,'a-divider':PassThrough,'a-space':PassThrough,'a-tooltip':PassThrough,
      'a-input':input,'a-select':input,'a-select-option':true,'a-input-number':input,'a-switch':true,'a-pagination':true,'a-table':true,
      'a-button':defineComponent({template:'<button><slot /></button>'}),
      'a-modal':defineComponent({props:['open'],emits:['ok'],template:'<section v-if="open"><slot /><button class="save" @click="$emit(\'ok\')">保存</button></section>'}),
      JsonParameterEditor:input,CronDesigner:true,'a-input-group':PassThrough,
    }}})
    await flushPromises()
    await wrapper.findAll('button').find(b=>b.text()==='新建')!.trigger('click')
    expect(wrapper.find('details.chain-examples').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('查看配置示例与边界说明')
    const instructions = wrapper.get('.chain-instructions')
    expect(instructions.findAll('li')).toHaveLength(5)
    expect(instructions.text()).toContain('断点执行（当日）')
    expect(instructions.text()).toContain('断点执行（每日）')
    await wrapper.get('section input[placeholder="请输入名称"]').setValue('chain')
    await wrapper.get('section input[placeholder="请输入编码"]').setValue('chain')
    await wrapper.get('input[aria-label="执行策略"]').setValue('RESUME_TODAY')
    await wrapper.get('input[aria-label="任务链调度类型"]').setValue('FIX_RATE')
    await wrapper.get('input[aria-label="固定速度秒数"]').setValue('7')
    await wrapper.get('input[aria-label="任务链过期策略"]').setValue('FIRE_ONCE_NOW')
    await wrapper.get('input[aria-label="执行失败调度策略"]').setValue('STOP')
    await wrapper.get('.save').trigger('click');await flushPromises()
    expect(createChainMock).toHaveBeenCalledWith(expect.objectContaining({commandId:expect.any(String),definition:expect.objectContaining({name:'chain',executionStrategy:'RESUME_TODAY',misfireStrategy:'FIRE_ONCE_NOW',failureScheduleStrategy:'STOP',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,fixedRateSeconds:7,enabled:false,cronExpression:null,cronTimezone:'UTC'})}))
  })
  it('separates publication, execution version and draft hint without a second scheduling switch', async () => {
    chainListMock.mockResolvedValue({ records: [{ id: 10, name: 'chain', enabled: true, currentVersionId: 102, currentVersionNo: 2, draftVersionNo: 3, publicationStatus: 'PUBLISHED' }], total: 1 })
    const wrapper = mount(Chain, { global: { stubs: {
      'a-table': defineComponent({ props: ['dataSource', 'columns'], template: '<div v-if="dataSource.length"><div v-for="column in columns" :key="column.key"><slot name="bodyCell" :column="column" :record="dataSource[0]" /></div></div>' }),
      'a-button': defineComponent({ props: ['disabled'], template: '<button :disabled="disabled"><slot /></button>' }),
      'a-popconfirm': defineComponent({ props: ['title', 'disabled'], emits: ['confirm'], template: '<div><slot /><button :disabled="disabled" @click="$emit(\'confirm\')">{{ title }}</button></div>' }),
      'a-space': PassThrough, 'a-tooltip': PassThrough, 'a-form': PassThrough, 'a-form-item': PassThrough,
      'a-input': PassThrough, 'a-modal': true, 'a-pagination': true,
    } } })
    await flushPromises()
    expect(wrapper.text()).toContain('节点编排')
    expect(wrapper.text()).toContain('已发布')
    expect(wrapper.text()).toContain('v2')
    expect(wrapper.get('[aria-label="有草稿 v3"]').attributes('title')).toBe('有草稿 v3')
    expect(wrapper.text()).toContain('运行记录')
    expect(wrapper.text()).not.toContain('停止 CHAIN')
    expect(wrapper.text()).not.toContain('开启自动调度')
    expect(wrapper.text()).not.toContain('关闭自动调度')
    expect(updateChainMock).not.toHaveBeenCalled()
  })
  beforeEach(() => {
    configureSchedulingTestHost(() => ({ authorities: ['scheduling:console:config', 'scheduling:run:control','scheduling:chain:list','scheduling:chain:read','scheduling:chain:create','scheduling:chain:edit','scheduling:chain:delete','scheduling:chain:activate','scheduling:chain:execute'] }))
    vi.clearAllMocks()
    routeState.query = {}
    chainListMock.mockResolvedValue({ records: [], total: 0 })
  })

  it('does not project legacy config or wildcard as permission to create chains', async () => {
    configureSchedulingTestHost(() => ({id:'7',activeScopeType:'TENANT',activeScopeId:'9',activeTenantId:'9',authorities:['scheduling:console:config','scheduling:*']}))
    const wrapper = mount(Chain,{global:{stubs:{'a-table':true,'a-form':PassThrough,'a-form-item':PassThrough,'a-space':PassThrough,'a-input':true,'a-pagination':true,'a-modal':true,'a-button':defineComponent({template:'<button><slot /></button>'})}}})
    await flushPromises()
    expect(wrapper.findAll('button').some(button=>button.text()==='新建')).toBe(false)
    expect(createChainMock).not.toHaveBeenCalled()
  })

  it('refreshes publication and enables execution when returning from the embedded editor', async () => {
    const chain = { id: 718, name: '验收任务链', enabled: true, publicationStatus: 'UNPUBLISHED' }
    chainListMock.mockResolvedValue({ records: [chain], total: 1 })
    const wrapper = mount(Chain, { global: { stubs: {
      'a-table': defineComponent({ props: ['dataSource', 'columns'], template: '<div v-for="record in dataSource" :key="record.id"><div v-for="column in columns" :key="column.key"><slot name="bodyCell" :column="column" :record="record" /></div></div>' }),
      'a-button': defineComponent({ props: ['disabled'], template: '<button :disabled="disabled"><slot /></button>' }),
      'a-popconfirm': PassThrough, 'a-tooltip': PassThrough, 'a-space': PassThrough,
      'a-form': PassThrough, 'a-form-item': PassThrough, 'a-input': PassThrough,
      'a-modal': true, 'a-pagination': true,
    } } })
    await flushPromises()
    expect(wrapper.text()).toContain('未发布')
    expect(wrapper.findAll('button').find(button => button.text() === '执行一次')!.attributes('disabled')).toBeDefined()
    const calls = chainListMock.mock.calls.length
    routeState.query = { editor: '1', id: '718' }
    await flushPromises()
    expect(chainListMock).toHaveBeenCalledTimes(calls)
    chainListMock.mockResolvedValue({ records: [{ ...chain, publicationStatus: 'PUBLISHED', currentVersionId: 719, currentVersionNo: 1 }], total: 1 })
    routeState.query = {}
    await flushPromises()
    expect(chainListMock).toHaveBeenCalledTimes(calls + 1)
    expect(wrapper.text()).toContain('已发布')
    expect(wrapper.text()).toContain('v1')
    expect(wrapper.findAll('button').find(button => button.text() === '执行一次')!.attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('should reload CHAIN list when active scope changes', async () => {
    mount(Chain, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-table': defineComponent({ template: '<div class="chain-table-stub" />' }),
          'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          'a-textarea': PassThrough,
          'a-input-group': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-switch': PassThrough,
          'a-popconfirm': defineComponent({ template: '<div><slot /></div>' }),
          'a-space': PassThrough,
          'a-tag': PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          CronDesigner: PassThrough,
        },
      },
    })
    await flushPromises()
    const afterMount = chainListMock.mock.calls.length
    expect(afterMount).toBeGreaterThan(0)

    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()

    expect(chainListMock.mock.calls.length).toBeGreaterThan(afterMount)
  })
})
