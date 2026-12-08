import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { ref, nextTick, reactive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import Antd, { message } from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ list: vi.fn(), read: vi.fn(), download: vi.fn(), identity: { user: null as any } }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks.identity }))
vi.mock('@tiny-platform/export-ui/api/export', async importOriginal => ({
  ...await importOriginal<typeof import('@tiny-platform/export-ui/api/export')>(),
  exportApi: { listTasks: mocks.list, getTask: mocks.read }, exportDownload: mocks.download,
}))
vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({ useThrottle: (fn: any) => fn }))
const route = reactive({ query: {} as Record<string, string | string[]> })
vi.mock('vue-router', () => ({ useRoute: () => route }))
import ExportTask from './ExportTask.vue'
enableAutoUnmount(afterEach)
const row = { id: '9007199254740993', taskId: '00000000-0000-4000-8000-000000000007', tenantId: '21', recordedRequester: 'historical-requester', status: 'PUBLISHED', totalRows: '9007199254740993' }
beforeEach(() => {
  vi.clearAllMocks()
  route.query = {}
  mocks.identity.user = ref({ id: '7', activeScopeType: 'TENANT', activeTenantId: '21', activeScopeId: '21', permissionsVersion: 'v1', authorities: ['export:task:list', 'export:task:read'] })
  mocks.list.mockResolvedValue([row]); mocks.read.mockResolvedValue(row)
})
afterEach(() => { document.body.innerHTML = '' })
function render() { return mount(ExportTask, { attachTo: document.body, global: { plugins: [Antd], stubs: { VueDraggable: true, ExportTaskExamples: true } } }) }
function button(label: string) { const found=Array.from(document.querySelectorAll('button')).find(node => node.textContent?.replace(/\s/g,'') === label); if (!found) throw new Error('Missing button '+label); return found }
it('uses the tenant query and independent read action without deriving download', async () => {
  const wrapper=render(); await flushPromises(); expect(mocks.list).toHaveBeenCalledWith(false)
  expect(wrapper.text()).toContain(row.totalRows); expect(wrapper.text()).not.toContain('下载')
  button('详情').click(); await flushPromises(); expect(mocks.read).toHaveBeenCalledWith(false, row.taskId)
  expect(wrapper.text()).toContain('发起记录')
})
it('uses valid deep links and restores history while preserving edits to the task filter', async () => {
  const other = { ...row, id: '8', taskId: '00000000-0000-4000-8000-000000000008' }
  mocks.list.mockResolvedValue([row, other])
  route.query = { taskId: row.taskId }
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain(row.taskId)
  expect(wrapper.text()).not.toContain(other.taskId)

  route.query = {}
  await nextTick()
  expect(wrapper.text()).toContain(row.taskId)
  expect(wrapper.text()).toContain(other.taskId)

  route.query = { taskId: [row.taskId, other.taskId] }
  await nextTick()
  expect(wrapper.text()).toContain(other.taskId)

  route.query = { taskId: row.taskId }
  await nextTick()
  await wrapper.get('input[placeholder="请输入任务ID"]').setValue(other.taskId)
  route.query = {}
  await nextTick()
  expect(wrapper.text()).not.toContain(row.taskId)
  expect(wrapper.text()).toContain(other.taskId)
})
it('does not accept old export authority as the new query action', async () => {
  mocks.identity.user.value.authorities=['system:export:manage']; const wrapper=render(); await flushPromises()
  expect(mocks.list).not.toHaveBeenCalled(); expect(wrapper.text()).toContain('需要当前作用域')
})
it('drops a late list response after scope change', async () => {
  let resolve!: (value: unknown) => void; mocks.list.mockReturnValueOnce(new Promise(done=>{resolve=done}))
  const wrapper=render(); await nextTick(); mocks.identity.user.value={...mocks.identity.user.value,activeTenantId:'22',activeScopeId:'22',authorities:[]}; await flushPromises()
  resolve([row]); await flushPromises(); expect(wrapper.text()).not.toContain(row.taskId)
})
it('drops an in-flight detail when permissions change', async () => {
  let resolve!: (value: unknown)=>void; mocks.read.mockReturnValueOnce(new Promise(done=>{resolve=done}))
  render(); await flushPromises(); button('详情').click(); await nextTick()
  mocks.identity.user.value={...mocks.identity.user.value,permissionsVersion:'v2',authorities:['export:task:list']}; await flushPromises()
  resolve(row); await flushPromises(); expect(document.querySelector('.ant-drawer-open')).toBeNull()
})
it('refreshes an existing task tab when a newly queued task is targeted', async () => {
  const pending = { ...row, status: 'PENDING' }
  mocks.list.mockResolvedValueOnce([]).mockResolvedValueOnce([pending])
  const wrapper = render()
  await flushPromises()
  route.query = { taskId: pending.taskId }
  await flushPromises()
  expect(mocks.list).toHaveBeenCalledTimes(2)
  expect(wrapper.text()).toContain(pending.taskId)
  expect(mocks.download).not.toHaveBeenCalled()
})

it('shows increasing processed rows for the targeted platform task and enables download only on publication', async () => {
  mocks.identity.user.value = { id: '7', activeScopeType: 'PLATFORM', activeScopeId: null, activeTenantId: null,
    authorities: ['platform:export:task:list', 'platform:export:download'] }
  route.query = { taskId: row.taskId }
  const running = { ...row, tenantId: null, status: 'RUNNING', totalRows: null, progress: null }
  mocks.list.mockResolvedValueOnce([{ ...running, processedRows: '18432' }])
    .mockResolvedValueOnce([{ ...running, processedRows: '52992' }])
    .mockResolvedValueOnce([{ ...running, status: 'PUBLISHED', processedRows: '100001', totalRows: '100001', progress: 100 }])
  const wrapper = render()
  await flushPromises()
  for (const count of ['18432', '52992']) {
    expect(wrapper.text()).toContain(row.taskId)
    expect(wrapper.text()).toContain('运行中')
    expect(wrapper.text()).toContain(`已处理 ${count} 行`)
    expect(wrapper.find('.ant-progress').exists()).toBe(false)
    expect(button('下载').disabled).toBe(true)
    await wrapper.get('[aria-label="reload"]').trigger('click')
    await flushPromises()
  }
  expect(wrapper.text()).toContain(row.taskId)
  expect(wrapper.text()).toContain('已发布')
  expect(button('下载').disabled).toBe(false)
  expect(mocks.download).not.toHaveBeenCalled()
})

it('keeps task details closed on conflict until the user retries', async () => {
  const warning = vi.spyOn(message, 'warning').mockImplementation(() => (() => {}) as ReturnType<typeof message.warning>)
  try {
    mocks.read.mockRejectedValueOnce({ response: { status: 409 } })
    const wrapper = render()
    await flushPromises()
    button('详情').click()
    await flushPromises()
    expect(warning).toHaveBeenCalledWith('导出任务状态已变化，请重新查看')
    expect(mocks.read).toHaveBeenCalledTimes(1)
    expect(document.querySelector('.ant-drawer-open')).toBeNull()
    button('详情').click()
    await flushPromises()
    expect(mocks.read).toHaveBeenCalledTimes(2)
    expect(document.querySelector('.ant-drawer-open')).not.toBeNull()
    mocks.list.mockRejectedValueOnce({ response: { status: 409 } })
    await wrapper.get('[aria-label="reload"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('导出任务状态已变化，请刷新列表')
    expect(wrapper.find('table').exists()).toBe(false)
    expect(document.querySelector('.ant-drawer-open')).toBeNull()
    expect(wrapper.text()).not.toContain(row.totalRows)
    mocks.list.mockResolvedValueOnce([])
    await wrapper.get('[aria-label="reload"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.find('table').exists()).toBe(true)
  } finally {
    warning.mockRestore()
  }
})
it('clears stale rows and an open detail after list access is denied', async () => {
  mocks.identity.user.value.authorities.push('tenant:export:download')
  const wrapper = render()
  await flushPromises()
  button('详情').click()
  await flushPromises()
  expect(document.querySelector('.ant-drawer-open')).not.toBeNull()
  mocks.list.mockRejectedValueOnce({ response: { status: 403 } })
  await wrapper.get('[aria-label="reload"]').trigger('click')
  await flushPromises()
  expect(wrapper.get('[role="alert"]').text()).toContain('当前无权查看导出任务列表')
  expect(document.querySelector('.ant-drawer-open')).toBeNull()
  expect(wrapper.text()).not.toContain(row.taskId)
  expect(wrapper.text()).not.toContain('下载')
  expect(mocks.download).not.toHaveBeenCalled()
})
it('uses native platform queries and rejects rows from a tenant', async () => {
  mocks.identity.user.value={id:'7',activeScopeType:'PLATFORM',activeTenantId:null,activeScopeId:null,authorities:['platform:export:task:list']}
  const wrapper=render(); await flushPromises(); expect(mocks.list).toHaveBeenCalledWith(true); expect(wrapper.text()).not.toContain(row.taskId)
})

it('downloads PUBLISHED only with independent native permission and destroys blob URL',async()=>{
 mocks.identity.user.value.authorities.push('tenant:export:download');mocks.download.mockResolvedValue(new Blob(['owned']))
 const create=vi.fn(()=> 'blob:owned'),revoke=vi.fn();Object.defineProperty(URL,'createObjectURL',{configurable:true,value:create});Object.defineProperty(URL,'revokeObjectURL',{configurable:true,value:revoke})
 const click=vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{})
 try {
  const wrapper=render();await flushPromises();button('下载').click();await flushPromises()
  expect(mocks.download.mock.calls[0][0]).toBe(row.taskId);expect(click).toHaveBeenCalledTimes(1);expect(revoke).not.toHaveBeenCalled();await vi.waitFor(()=>expect(revoke).toHaveBeenCalledWith('blob:owned'), {timeout:2000})
  expect(wrapper.text()).toContain('已下载')
  expect(button('下载').disabled).toBe(true)
  button('下载').click();await flushPromises()
  expect(mocks.download).toHaveBeenCalledTimes(1)
 } finally { click.mockRestore() }
})
it('preserves an in-flight download and delivered state across a list refresh', async () => {
  mocks.identity.user.value.authorities.push('tenant:export:download')
  let releaseFile!: (file: Blob) => void
  let releaseList!: (rows: Array<typeof row>) => void
  mocks.download.mockReturnValueOnce(new Promise(resolve => { releaseFile = resolve }))
  const wrapper = render()
  await flushPromises()
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  const create = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:refresh')
  try {
    button('下载').click()
    await nextTick()
    const stillCurrent = mocks.download.mock.calls[0][2] as () => boolean
    mocks.list.mockReturnValueOnce(new Promise(resolve => { releaseList = resolve }))
    await wrapper.get('[aria-label="reload"]').trigger('click')
    expect(stillCurrent()).toBe(true)
    releaseFile(new Blob(['file']))
    await flushPromises()
    expect(click).toHaveBeenCalledOnce()
    releaseList([row])
    await flushPromises()
    expect(wrapper.text()).toContain('已下载')
    expect(button('下载').disabled).toBe(true)
  } finally {
    click.mockRestore()
    create.mockRestore()
  }
})
it.each([['DELIVERED','已下载'],['EXPIRED','已过期']])('renders %s and keeps download disabled', async (status, label) => {
  mocks.identity.user.value.authorities.push('tenant:export:download')
  mocks.list.mockResolvedValue([{ ...row, status }])
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain(label)
  expect(button('下载').disabled).toBe(true)
})
it('retired coarse export permission grants neither download nor example creation',async()=>{
 mocks.identity.user.value.authorities.push('system:export:manage');const w=render();await flushPromises();expect(w.text()).not.toContain('下载');expect(w.findAll('button').some(b=>b.text().replace(/\s/g,'')==='示例')).toBe(false)
})
it('aborts pending output and drops late blob after original permissions version changes',async()=>{
 let resolve!: (b:Blob)=>void;mocks.download.mockReturnValue(new Promise(r=>resolve=r));mocks.identity.user.value.authorities.push('tenant:export:download');render();await flushPromises();button('下载').click();await nextTick()
 const signal=mocks.download.mock.calls[0][3] as AbortSignal;mocks.identity.user.value={...mocks.identity.user.value,permissionsVersion:'v2'};await nextTick();expect(signal.aborted).toBe(true)
 const create=vi.spyOn(URL,'createObjectURL');create.mockClear();resolve(new Blob(['late']));await flushPromises();expect(create).not.toHaveBeenCalled();create.mockRestore()
})
