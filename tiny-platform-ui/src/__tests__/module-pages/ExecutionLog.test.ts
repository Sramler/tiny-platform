import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ listExecutionLogs: vi.fn(), getExecutionLog: vi.fn() }))
const route = vi.hoisted(() => ({ query: { taskId: '941' } as Record<string,string> }))
vi.mock('vue-router', () => ({ useRoute: () => route }))
vi.mock('@tiny-platform/scheduling-ui/api', () => api)
import ExecutionLog from '@tiny-platform/scheduling-ui/pages/ExecutionLog.vue'
const Pass = defineComponent({ setup(_, { slots }) { return () => h('div', slots.default?.()) } })
const Button = defineComponent({ setup(_, { slots }) { return () => h('button', slots.default?.()) } })
const Table = defineComponent({ props: ['dataSource'], setup(p, { slots }) { return () => h('div', (p.dataSource || []).map((record: unknown) => slots.bodyCell?.({ column: { key: 'detail' }, record }))) } })
const Alert = defineComponent({ props: ['message','description'], setup(p) { return () => h('div', [String(p.message),p.description ? String(p.description) : '']) } })
function render() { return mount(ExecutionLog, { global: { stubs: {
  ExecutionControlPanel: true,
  AForm: Pass, AFormItem: Pass, AInput: true, ASelect: Pass, ASelectOption: Pass, ARangePicker: true,
  AButton: Button, AAlert: Alert, ATable: Table, ADrawer: Pass, ADescriptions: Pass,
  ADescriptionsItem: Pass, ASpace: Pass, ASwitch: true, AEmpty: true, ATimeline: Pass, ATimelineItem: Pass,
} } }) }
describe('ExecutionLog', () => {
  beforeEach(() => { vi.clearAllMocks(); route.query={taskId:'941'}; api.listExecutionLogs.mockResolvedValue({ content: [{ id: '100', attempt: 2 }], totalElements: 1 }) })
  it('opens the linked chain instance and selected attempt without another click', async () => {
    route.query={chainId:'10',instanceId:'201',attempt:'1'}
    api.getExecutionLog.mockResolvedValue({instance:{id:'201',attempt:2},selectedAttempt:1,attempts:[{attempt:1,result:'first attempt'}],events:[],nextCursor:'0'})
    const wrapper=render(); await flushPromises()
    expect(api.getExecutionLog).toHaveBeenCalledWith('201',1)
    expect(api.listExecutionLogs).toHaveBeenCalledWith(expect.objectContaining({chainId:'10'}))
    expect(wrapper.get('[data-testid="attempt-result"]').text()).toBe('first attempt')
    wrapper.unmount()
  })
  it('inherits the task filter and opens the current attempt with its business result', async () => {
    api.getExecutionLog.mockResolvedValue({ instance: { id: '100', attempt: 2 }, attempts: [{ attempt: 1, result: 'old' }, { attempt: 2, result: 'final result' }], events: [], nextCursor: '0' })
    const wrapper=render(); await flushPromises()
    expect(api.listExecutionLogs).toHaveBeenCalledWith(expect.objectContaining({ taskId: '941', page: 0, size: 20 }))
    await wrapper.findAll('button').find(b => b.text()==='日志详情')!.trigger('click'); await flushPromises()
    expect(api.getExecutionLog).toHaveBeenCalledWith('100', 2)
    expect(wrapper.get('[data-testid="attempt-result"]').text()).toBe('final result')
    wrapper.unmount()
  })
  it('shows an initial detail request failure even without a detail payload', async () => {
    api.getExecutionLog.mockRejectedValue(new Error('denied'))
    const wrapper=render(); await flushPromises()
    await wrapper.findAll('button').find(b => b.text()==='日志详情')!.trigger('click'); await flushPromises()
    expect(wrapper.text()).toContain('读取执行详情失败'); wrapper.unmount()
  })
  it.each([false,true])('shows blocked dispatch as retained PENDING work with its existing recovery path (chain=%s)',async(chain)=>{
    api.getExecutionLog.mockResolvedValue({instance:{id:'100',attempt:2,status:'PENDING',dispatchStatus:'PENDING',dispatchState:'BLOCKED',dispatchReason:'ORIGINAL_POLICY_REJECTED',...(chain?{chainId:'10'}:{})},attempts:[],events:[],nextCursor:'0'})
    const wrapper=render();await flushPromises();await wrapper.findAll('button').find(b=>b.text()==='日志详情')!.trigger('click');await flushPromises()
    expect(wrapper.text()).toContain('已停止自动派发');expect(wrapper.text()).toContain('PENDING');expect(wrapper.text()).toContain('ORIGINAL_POLICY_REJECTED')
    expect(wrapper.text()).toContain(chain?'原授权已失效时，需要发起新的任务链运行':'通过任务的“执行”创建新实例')
    expect(wrapper.findAll('button').some(button=>/自动恢复|解除阻断/.test(button.text()))).toBe(false)
    expect(api.getExecutionLog).toHaveBeenCalledTimes(1);wrapper.unmount()
  })
  it('shows bounded dispatch retry without representing a business retry or completion',async()=>{
    api.getExecutionLog.mockResolvedValue({instance:{id:'100',attempt:2,status:'PENDING',dispatchState:'RETRY',dispatchNextAt:'2026-11-10 19:00:00'},attempts:[],events:[],nextCursor:'0'})
    const wrapper=render();await flushPromises();await wrapper.findAll('button').find(b=>b.text()==='日志详情')!.trigger('click');await flushPromises()
    expect(wrapper.text()).toContain('派发暂态故障，等待重试：2026-11-10 19:00:00');expect(wrapper.text()).toContain('尚无最终结果');wrapper.unmount()
  })
  it('keeps control-node advancement and cancellation cleanup diagnoses separate without offering a reset',async()=>{
    api.getExecutionLog.mockResolvedValue({instance:{id:'100',attempt:2,chainId:'10',nodeType:'SUBCHAIN',status:'CANCELLED',dispatchState:'BLOCKED',dispatchReason:'ORIGINAL_POLICY_REJECTED',controlCleanup:{state:'BLOCKED',reason:'ORIGINAL_DELEGATION_EXPIRED',parentStateRevision:'3',childRunId:'201'}},attempts:[],events:[],nextCursor:'0'})
    const wrapper=render();await flushPromises();await wrapper.findAll('button').find(b=>b.text()==='日志详情')!.trigger('click');await flushPromises()
    expect(wrapper.text()).toContain('控制节点不能单独重新触发');expect(wrapper.text()).not.toContain('可通过“触发节点”')
    expect(wrapper.text()).toContain('子链清理已阻断');expect(wrapper.text()).toContain('ORIGINAL_POLICY_REJECTED');expect(wrapper.text()).toContain('ORIGINAL_DELEGATION_EXPIRED')
    expect(wrapper.text()).toContain('不表示子执行或物理占用已释放')
    expect(wrapper.findAll('button').some(button=>/解除阻断|重置清理|自动恢复/.test(button.text()))).toBe(false)
    expect(api.getExecutionLog).toHaveBeenCalledTimes(1);wrapper.unmount()
  })
})
