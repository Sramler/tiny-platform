import { flushPromises, mount } from '@vue/test-utils'
import { Form } from 'ant-design-vue'
import { reactive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import GenerationPlanSubmission from './GenerationPlanSubmission.vue'
import type { GenerationSubmission } from '../../api/demoGeneration'

const api = vi.hoisted(() => ({ reserve: vi.fn(), prepare: vi.fn(), commit: vi.fn(), read: vi.fn(), execution: vi.fn(), unchanged: vi.fn() }))
vi.mock('../../api/demoGeneration', async importOriginal => ({
  ...await importOriginal<typeof import('../../api/demoGeneration')>(),
  reserveGeneration: api.reserve, prepareGeneration: api.prepare, commitGeneration: api.commit,
  readGenerationReservation: api.read, readGenerationExecution: api.execution,
}))
vi.mock('../../api/demoExportUsage', () => ({ nativeDemoContextUnchanged: api.unchanged }))
const owner = { subjectId: '7', scopeType: 'PLATFORM' as const, scopeId: null, permissionsVersion: 'p1' }
const command = '12345678-1234-1234-1234-123456789abc'
const receipt = { jobId: '22345678-1234-1234-1234-123456789abc', status: 'PENDING', preview: owner }
function draft() {
  return reactive<GenerationSubmission>({ commandId: command, input: { firstDate: '2026-12-05', days: 7, rowsPerDay: 2000, productCode: 'OWNED', targetRows: 100000 }, expiresAt: new Date(Date.now() + 900000).toISOString(), owner, phase: 'draft' })
}
let page: ReturnType<typeof mount>
function render(session: GenerationSubmission) {
  page = mount(GenerationPlanSubmission, { props: { session }, global: { components: { AForm: Form }, stubs: {
    'a-alert': { props: ['message'], template: '<p>{{message}}</p>' },
    'a-form-item': { props:['label'], template:'<label>{{label}}<slot/></label>' },
    'a-input': { props:['value','disabled'], template:'<input :value="value" :disabled="disabled" />' },
    'a-input-number': { props:['value','disabled'], emits:['update:value'], template:'<input type="number" :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value === \'\' ? null : Number($event.target.value))" />' },
    'a-button': { props:['disabled','loading','htmlType'], template:'<button :type="htmlType || \'button\'" :disabled="disabled || loading"><slot/></button>' },
  } } })
}
async function submit() { await page.get('form').trigger('submit'); await flushPromises() }
function acceptCommit(s: any) { s.phase = 'submitted'; s.receipt = receipt; return receipt }
beforeEach(() => {
  vi.resetAllMocks()
  api.reserve.mockImplementation(async s => { s.phase = 'reserved' })
  api.prepare.mockImplementation(async s => { s.phase = 'prepared' })
  api.commit.mockImplementation(async s => acceptCommit(s))
})
afterEach(() => { page?.unmount(); vi.useRealTimers() })

it('keeps a single submit action for a 100,000-row request and passes the original command through all stages', async () => {
  const session = draft(); delete session.input.targetRows; render(session)
  expect(page.text()).toContain('14,000 条')
  await page.get('input[aria-label="目标总行数"]').setValue('100000')
  expect(page.text()).toContain('预计生成 100,000 条，分布在 50 天')
  expect(page.findAll('button').map(b => b.text())).toEqual(['生成测试数据'])
  expect(page.text()).not.toMatch(/固定生成计划|读取原计划|新建另一份计划|计划到期时间/)
  await submit()
  expect(api.reserve).not.toHaveBeenCalled()
  for (const step of [api.prepare, api.commit]) {
    expect(step).toHaveBeenCalledOnce(); expect(step).toHaveBeenCalledWith(session)
  }
  expect(page.emitted('submitted')).toEqual([[receipt]])
})
it('uses days times rows per day again when the target is cleared', async () => {
  const session = draft(); render(session)
  await page.get('input[aria-label="生成天数"]').setValue('10')
  await page.get('input[aria-label="每天生成行数"]').setValue('10000')
  await page.get('input[aria-label="目标总行数"]').setValue('')
  expect(page.text()).toContain('100,000 条')
  await submit()
  expect(session.input).toMatchObject({days:10,rowsPerDay:10000})
  expect(session.input).not.toHaveProperty('targetRows')
  expect(api.prepare).toHaveBeenCalledOnce()
})
it('keeps submitting the same form once while a slow request is in progress', async () => {
  const session = draft(); let finish!: () => void
  api.prepare.mockImplementationOnce(() => new Promise<void>(resolve => { finish = () => { session.phase = 'prepared'; resolve() } }))
  render(session); await submit(); await submit(); expect(api.prepare).toHaveBeenCalledOnce()
  finish(); await flushPromises(); expect(api.commit).toHaveBeenCalledOnce()
})
it('reads back a lost direct preparation and commits the original request', async () => {
  vi.useFakeTimers(); const session = draft()
  api.prepare.mockImplementationOnce(async () => { session.phase = 'prepare-unknown'; throw new Error('timeout') })
  api.read.mockImplementationOnce(async () => { session.phase = 'prepared' })
  render(session); await submit(); expect(api.commit).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(3000); await flushPromises()
  expect(api.read).toHaveBeenCalledWith(session); expect(api.reserve).not.toHaveBeenCalled(); expect(api.prepare).toHaveBeenCalledOnce(); expect(api.commit).toHaveBeenCalledOnce()
})
it('recovers a submitted command after reload via reads, without repeating commits', async () => {
  const session = draft(); session.phase = 'commit-unknown'; session.continueSubmission = true
  api.read.mockImplementationOnce(async s => { s.reservation = { status: 'SUBMITTED' } })
  api.execution.mockImplementationOnce(async s => acceptCommit(s)); render(session); await flushPromises()
  expect(api.read).toHaveBeenCalledOnce(); expect(api.execution).toHaveBeenCalledOnce(); expect(api.commit).not.toHaveBeenCalled(); expect(page.emitted('submitted')).toEqual([[receipt]])
})
it('preserves pending commands on read denials and provides a read-only status refresh', async () => {
  const session = draft(); session.phase = 'reserve-unknown'; session.continueSubmission = true
  api.read.mockRejectedValue({response:{status:403}}); render(session); await flushPromises()
  expect(page.text()).toContain('当前无法查看本次生成状态'); await page.get('button').trigger('click'); await flushPromises()
  expect(api.read).toHaveBeenCalledTimes(2); expect(api.reserve).not.toHaveBeenCalled(); expect(api.prepare).not.toHaveBeenCalled()
})
it('rechecks the original confirmation when the user resumes after a requested identity verification', async () => {
  const session = draft()
  api.prepare.mockImplementationOnce(async s => { s.phase = 'prepare-verification'; s.continueSubmission = false; throw { response: { status: 428, data: { code:'OPERATION_VERIFICATION_REQUIRED', action:'platform:demo:usage:generate' } } } })
  render(session); await submit(); expect(page.text()).toContain('完成身份验证'); expect(api.commit).not.toHaveBeenCalled()
  window.dispatchEvent(new Event('tiny:operation-verification-complete')); await flushPromises(); expect(api.commit).not.toHaveBeenCalled()
  await submit(); expect(api.reserve).not.toHaveBeenCalled(); expect(api.prepare).toHaveBeenCalledTimes(2); expect(api.commit).toHaveBeenCalledOnce()
})
it('does not commit after switching to a different form while preparation is pending', async () => {
  const first = draft(), second = draft(); second.commandId = '32345678-1234-1234-1234-123456789abc'
  let finish!: () => void; api.prepare.mockImplementationOnce(() => new Promise<void>(resolve => { finish = () => { first.phase = 'prepared'; resolve() } }))
  render(first); await submit(); await page.setProps({session:second}); finish(); await flushPromises()
  expect(api.prepare).toHaveBeenCalledOnce(); expect(api.commit).not.toHaveBeenCalled()
})
it('shows a legacy reserved plan without silently committing it on mount', async () => {
  const session = draft(); session.phase = 'reserved'; render(session); await flushPromises()
  expect(api.prepare).not.toHaveBeenCalled(); await submit(); expect(api.reserve).not.toHaveBeenCalled(); expect(api.prepare).toHaveBeenCalledOnce()
})
