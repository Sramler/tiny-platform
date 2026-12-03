import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import Antd, { message } from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ list: vi.fn(), read: vi.fn(), download: vi.fn(), identity: { user: null as any } }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks.identity }))
vi.mock('@tiny-platform/export-ui/api/export', () => ({ exportApi: { listTasks: mocks.list, getTask: mocks.read }, exportDownload: mocks.download }))
vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({ useThrottle: (fn: any) => fn }))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: {} }) }))
import ExportTask from './ExportTask.vue'
enableAutoUnmount(afterEach)
const row = { id: '9007199254740993', taskId: '00000000-0000-4000-8000-000000000007', tenantId: '21', recordedRequester: 'historical-requester', status: 'PUBLISHED', totalRows: '9007199254740993' }
beforeEach(() => {
  vi.clearAllMocks()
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
    expect(warning).toHaveBeenCalledWith('导出任务状态已变化，请刷新列表')
    expect(document.querySelector('.ant-drawer-open')).toBeNull()
    expect(wrapper.text()).not.toContain(row.totalRows)
  } finally {
    warning.mockRestore()
  }
})
it('uses native platform queries and rejects rows from a tenant', async () => {
  mocks.identity.user.value={id:'7',activeScopeType:'PLATFORM',activeTenantId:null,activeScopeId:null,authorities:['platform:export:task:list']}
  const wrapper=render(); await flushPromises(); expect(mocks.list).toHaveBeenCalledWith(true); expect(wrapper.text()).not.toContain(row.taskId)
})

it('downloads PUBLISHED only with independent native permission and destroys blob URL',async()=>{
 mocks.identity.user.value.authorities.push('tenant:export:download');mocks.download.mockResolvedValue(new Blob(['owned']))
 const create=vi.fn(()=> 'blob:owned'),revoke=vi.fn();Object.defineProperty(URL,'createObjectURL',{configurable:true,value:create});Object.defineProperty(URL,'revokeObjectURL',{configurable:true,value:revoke})
 const click=vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>{});render();await flushPromises();button('下载').click();await flushPromises()
 expect(mocks.download.mock.calls[0][0]).toBe(row.taskId);expect(click).toHaveBeenCalledTimes(1);expect(revoke).toHaveBeenCalledWith('blob:owned');click.mockRestore()
})
it('retired coarse export permission grants neither download nor example creation',async()=>{
 mocks.identity.user.value.authorities.push('system:export:manage');const w=render();await flushPromises();expect(w.text()).not.toContain('下载');expect(w.findAll('button').some(b=>b.text().replace(/\s/g,'')==='示例')).toBe(false)
})
it('aborts pending output and drops late blob after original permissions version changes',async()=>{
 let resolve!: (b:Blob)=>void;mocks.download.mockReturnValue(new Promise(r=>resolve=r));mocks.identity.user.value.authorities.push('tenant:export:download');render();await flushPromises();button('下载').click();await nextTick()
 const signal=mocks.download.mock.calls[0][3] as AbortSignal;mocks.identity.user.value={...mocks.identity.user.value,permissionsVersion:'v2'};await nextTick();expect(signal.aborted).toBe(true)
 const create=vi.spyOn(URL,'createObjectURL');create.mockClear();resolve(new Blob(['late']));await flushPromises();expect(create).not.toHaveBeenCalled();create.mockRestore()
})
