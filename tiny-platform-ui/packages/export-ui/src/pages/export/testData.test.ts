import { flushPromises, mount } from '@vue/test-utils'
import { computed, defineComponent, nextTick, reactive, ref, type Component } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { Form, FormItem, message, Modal } from 'ant-design-vue'
import { exportAuto, exportDownload } from '@tiny-platform/export-ui/api/export'
import { downloadExportFile } from './downloadExportFile'
const api = vi.hoisted(() => ({ status: vi.fn(), recovery: vi.fn(), list: vi.fn(), clear: vi.fn(), remove: vi.fn(), create: vi.fn(), retry: vi.fn(), restore: vi.fn(), generate: vi.fn(), view: vi.fn(), diagram: vi.fn(), edit: vi.fn(), update: vi.fn(), scope: '1' as string | null, platform: false, allowed: null as string[] | null, user: null as any }))
function stamp() { return { subjectId: api.user?.value?.userId ?? '7', scopeType: api.platform ? 'PLATFORM' : 'TENANT', scopeId: api.scope, permissionsVersion: api.user?.value?.permissionsVersion ?? 'p1' } }
vi.mock('@tiny-platform/export-ui/api/demoExportUsage', () => ({ demoExportUsageList: api.list, bulkDeleteDemoExportUsage: api.clear, getDemoExportUsage: api.view, getDemoApprovalDiagram: api.diagram, getDemoExportUsageForEdit: api.edit, getDemoUsageGenerationStatus: api.status, submitGenerationRetry: api.recovery, createDemoExportUsage: api.create, checkNativeDemoWriteResult: api.retry, restoreNativeDemoPending: api.restore, nativeDemoWriteUnresolved: (session: any) => !!session.pending || ['preparing','committing','unknown'].includes(session.attempt?.phase), updateDemoExportUsage: api.update, deleteDemoExportUsage: api.remove, nativeDemoContext: () => stamp(), nativeDemoContextUnchanged: (held: unknown) => { if (JSON.stringify(held) !== JSON.stringify(stamp())) throw new Error('Context changed') } }))
vi.mock('@tiny-platform/export-ui/api/export', async importOriginal => ({
 ...await importOriginal<typeof import('@tiny-platform/export-ui/api/export')>(),
 exportAuto: vi.fn(), exportDownload: vi.fn(),
}))
vi.mock('./ApprovalBpmnPreview.vue', () => ({ __esModule: true, default: { name: 'ApprovalBpmnPreview', props: ['selectedTransition'], emits: ['select'], template: '<div data-testid="approval-bpmn-preview" :data-selected="selectedTransition" />' } }))
vi.mock('./downloadExportFile', () => ({ downloadExportFile: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({ useThrottle: (fn: unknown) => fn }))
vi.mock('@tiny-platform/ui-infrastructure/utils/tenant', () => ({ getActiveTenantId: () => '9', getLoginMode: () => 'PLATFORM' }))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({ usePlatformScope: () => ({ isPlatformScope: computed(() => api.platform) }) }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: api.user ?? (api.user = ref({ userId: '7', activeScopeType: api.platform ? 'PLATFORM' : 'TENANT', activeScopeId: api.scope, permissionsVersion: 'p1' })), refreshSessionPrincipal: vi.fn(async () => null) }) }))
const route = reactive({ query: {} as Record<string, string> })
const navigation = vi.hoisted(() => ({ push: vi.fn(), taskPageVisible: false }))
vi.mock('vue-router', () => ({
 useRoute: () => route,
 useRouter: () => ({ push: navigation.push, replace: ({ query }: { query: Record<string, string> }) => { route.query = query } }),
}))
vi.mock('@tiny-platform/access-control-ui/composables/pageNavigation', () => ({ usePageNavigation: () => ({
 visible: (path: string) => path === '/export/task' && navigation.taskPageVisible,
}) }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({ useUiActionProjection: () => ({ loading: ref(false), visible: (key: string) => api.allowed === null || api.allowed.includes(key) }) }))
import TestData from './testData.vue'
beforeEach(() => { sessionStorage.clear(); route.query = {}; navigation.taskPageVisible = false })
const Box = defineComponent({ template: '<div><slot/><slot name="footer"/></div>' })
const Alert = defineComponent({ props: ['message', 'description'], template: '<div><slot name="message">{{ message }}</slot><slot name="description">{{ description }}</slot><slot name="action"/></div>' })
const Button = defineComponent({ props:['disabled'], template: '<button :disabled="disabled"><slot/></button>' })
// Ant Design Vue emits update:open(false) before close for both mask and close-button dismissal.
const Drawer = defineComponent({ props:['open'], emits:['update:open','close'], template:'<div v-if="open"><button data-testid="drawer-dismiss" @click="$emit(\'update:open\', false); $emit(\'close\')">关闭抽屉</button><slot/><slot name="footer"/></div>' })
const Input = defineComponent({ props:['value','disabled'], emits:['update:value'], template:'<input :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />' })
const NumberInput = defineComponent({ props:['value','disabled'], emits:['update:value'], template:'<input type="number" :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value === \'\' ? null : Number($event.target.value))" />' })
const Select = defineComponent({ props:['value','disabled','mode','options'], emits:['update:value'], setup(props,{emit}) { return { selection: computed({ get:()=>props.value, set:value=>emit('update:value',value) }) } }, template:'<select v-model="selection" :disabled="disabled" :multiple="mode === \'multiple\'"><option v-for="option in options" :key="option.value" :value="option.value">{{ option.label }}</option><slot /></select>' })
const Switch = defineComponent({ props:['checked','disabled'], emits:['update:checked'], template:'<input type="checkbox" :checked="checked" :disabled="disabled" @change="$emit(\'update:checked\', $event.target.checked)" />' })
function render(realForm = false) { const stubs: Record<string, Component> = { 'a-alert': Alert }; for (const name of ['form','form-item','input','input-number','select','select-option','tooltip','switch','dropdown','menu','menu-item','table','drawer','modal','checkbox','popover','radio','radio-group','date-picker','time-picker','input-password','textarea','slider','rate','tree-select','cascader','upload']) stubs[`a-${name}`] = Box; stubs['a-drawer'] = Drawer; stubs['a-switch'] = Switch; stubs['a-button'] = Button; stubs['a-table'] = defineComponent({ name:'DemoRowsStub', props:['dataSource','columns','loading','rowSelection'], template: `<div data-testid='demo-rows' :aria-busy='loading' :data-count='dataSource.length'><template v-for="record in dataSource"><slot name="bodyCell" :record="record" :column="{key: 'action', dataIndex: 'action'}" /></template></div>` }); stubs['a-textarea'] = defineComponent({ props:['value','disabled'], emits:['update:value'], template:'<textarea :value="value" :disabled="disabled" @input="$emit(\'update:value\', $event.target.value)" />' }); stubs['a-input'] = Input; stubs['a-input-password'] = Input; stubs['a-input-number'] = NumberInput; stubs['a-rate'] = NumberInput; stubs['a-select'] = Select; stubs['a-range-picker'] = defineComponent({props:['value','disabled'],emits:['update:value'],template:'<button :disabled="disabled" @click="$emit(\'update:value\', null)">清空范围</button>'}); stubs.VueDraggable = Box; stubs.GenerationPlanSubmission=defineComponent({props:['session'],emits:['submitted'],setup(props,{emit,expose}){expose({showSubmit:true,busy:false,submit:async()=>{if(JSON.stringify(props.session.owner)!==JSON.stringify(stamp()))return;const receipt=await api.generate();if(receipt)emit('submitted',receipt)}});return {}},template:'<div />'}); if (realForm) { stubs['a-form'] = Form; stubs['a-form-item'] = FormItem }
  return mount(TestData, { global: { stubs } }) }
async function flush() { await Promise.resolve(); await nextTick(); await Promise.resolve(); await nextTick() }
function record(id: string) { return { id, revision: '1', preview: stamp(), recordTenantId: api.scope, usageDate: '2026-10-09', productCode: 'native_demo', productName: 'Native', amount: 1, billable: true, status: 'ACTIVE', documentStatus: 'OPEN', documentTransitions: ['SUBMIT'], documentHistory: [] } }
describe('native demo page current scope and explicit commands', () => {
 beforeEach(() => { vi.clearAllMocks(); api.allowed = null; api.user = null; api.scope = '1'; api.platform = false; api.list.mockResolvedValue({ records: [], total: 0 }); api.create.mockResolvedValue({}); api.restore.mockImplementation((session: any)=>!!session.pending) })
 it('queries current scope without accepting an arbitrary tenant selector', async () => { api.scope = null; api.platform = true; const page = render(); await flush(); expect(api.list).toHaveBeenCalledWith({ purpose: 'view', productCode: '', status: undefined, documentStatus: undefined, current: 1, pageSize: 10 }, false); expect(page.text()).not.toContain('单次最多 10000 条'); expect(api.list.mock.calls[0]![0]).not.toHaveProperty('activeTenantId'); page.unmount() })
 it('discovers editable rows without requesting independent view', async () => { api.allowed=['demo-usage-update'];const page=render();await flush();expect(api.list.mock.calls.map(call=>call[0].purpose)).toEqual(['edit']);page.unmount() })
 it('keeps current-page scope when the server queues that export', async () => {
  api.allowed = ['demo-export-sync']
  const taskId = 'bb3d9e4f-4eef-44cf-b3dd-45b3770b5c47'
  vi.mocked(exportAuto).mockResolvedValueOnce({
   mode: 'ASYNC', task: { taskId, subjectId: '7', scopeType: 'TENANT', scopeId: '1', status: 'QUEUED', authorityUntil: '2030-01-01T00:00:00Z' },
  })
  const page = render()
  try {
   await flush()
   const buttons = page.findAll('button')
   expect(buttons.some(button => button.text().includes('导出全部筛选结果'))).toBe(false)
   await buttons.find(button => button.text().includes('导出当前页'))!.trigger('click')
   await flush()
   expect(vi.mocked(exportAuto).mock.calls[0]?.[0].request.sheets).toEqual([
    expect.objectContaining({ dataset: 'demo_export_usage', filters: { __mode: 'page', __page: 1, __pageSize: 10 } }),
   ])
   expect(page.get('[data-testid="demo-export-task"]').text()).toContain(taskId)
   expect(page.findAll('button').some(button => button.text() === '下载文件')).toBe(false)
  } finally {
   page.unmount()
  }
 })
 it('exports the displayed filters while the search form has an unapplied edit', async () => {
  api.allowed = ['demo-usage-view', 'demo-export-async']
  api.list.mockResolvedValue({ records: [record('27')], total: 1 })
  vi.mocked(exportAuto).mockResolvedValueOnce({ mode: 'ASYNC', task: { taskId: 'bb3d9e4f-4eef-44cf-b3dd-45b3770b5c47', subjectId: '7', scopeType: 'TENANT', scopeId: '1', status: 'QUEUED', authorityUntil: '2030-01-01T00:00:00Z' } })
  const page = render()
  try {
   await flush()
   const filter = page.get('[label="产品编码"] input')
   await filter.setValue('from-active-search')
   await page.findAll('button').find(button => button.text() === '搜索')!.trigger('click')
   await flush()
   await filter.setValue('')
   await page.findAll('button').find(button => button.text().includes('导出全部筛选结果'))!.trigger('click')
   await flush()
   expect(vi.mocked(exportAuto).mock.calls[0]?.[0].request.sheets).toEqual([
    expect.objectContaining({ filters: { productCode: 'from-active-search' } }),
   ])
  } finally {
   page.unmount()
  }
 })
 it('opens the task tab at the exact accepted async task', async () => {
  api.allowed = ['demo-export-async']
  navigation.taskPageVisible = true
  const taskId = 'bb3d9e4f-4eef-44cf-b3dd-45b3770b5c47'
  vi.mocked(exportAuto).mockResolvedValueOnce({ mode: 'ASYNC', task: {
   taskId, subjectId: '7', scopeType: 'TENANT', scopeId: '1', status: 'PENDING', authorityUntil: '2030-01-01T00:00:00Z',
  } })
  const page = render()
  try {
   await flush()
   expect(page.findAll('button').some(button => button.text() === '导出任务')).toBe(false)
   expect(navigation.push).not.toHaveBeenCalled()
   await page.findAll('button').find(button => button.text().includes('导出全部筛选结果'))!.trigger('click')
   await flush()
   expect(exportAuto).toHaveBeenCalledOnce()
   expect(navigation.push).toHaveBeenCalledExactlyOnceWith({ path: '/export/task', query: { taskId } })
   expect(page.find('[data-testid="demo-export-task"]').exists()).toBe(false)
   expect(exportDownload).not.toHaveBeenCalled()
  } finally {
   page.unmount()
  }
 })
 it('downloads a synchronous export without opening the task tab', async () => {
  api.allowed = ['demo-export-async']
  navigation.taskPageVisible = true
  const file = new Blob(['xlsx'])
  vi.mocked(exportAuto).mockResolvedValueOnce({ mode: 'SYNC', file })
  const page = render()
  try {
   await flush()
   await page.findAll('button').find(button => button.text().includes('导出全部筛选结果'))!.trigger('click')
   await flush()
   expect(downloadExportFile).toHaveBeenCalledWith(file, expect.stringMatching(/\.xlsx$/))
   expect(navigation.push).not.toHaveBeenCalled()
  } finally {
   page.unmount()
  }
 })
 it('downloads the exact background receipt from the original page using independent download authority', async () => {
  api.allowed = []
  api.platform = true
  api.scope = null
  api.user = ref({ userId: '7', activeScopeType: 'PLATFORM', activeScopeId: null,
   authorizationContractVersion: '2', authorities: ['platform:export:download'], permissionsVersion: 'p1' })
  const taskId = 'bb3d9e4f-4eef-44cf-b3dd-45b3770b5c47'
  route.query = { exportTaskId: taskId }
  const file = new Blob(['xlsx'])
  vi.mocked(exportDownload).mockRejectedValueOnce(new Error('File unavailable')).mockResolvedValueOnce(file)
  const page = render()
  try {
   const receipt = page.get('[data-testid="demo-export-task"]')
   expect(page.findAll('button').some(button => button.text() === '导出任务')).toBe(false)
   await receipt.get('button').trigger('click')
   await flush()
   expect(receipt.text()).toContain('文件暂时无法下载')
   expect(downloadExportFile).not.toHaveBeenCalled()
   await receipt.get('button').trigger('click')
   await flush()
   expect(exportDownload).toHaveBeenCalledWith(taskId, api.user.value, expect.any(Function), expect.any(AbortSignal))
   expect(downloadExportFile).toHaveBeenCalledWith(file, `export-${taskId}.xlsx`)
   expect(exportAuto).not.toHaveBeenCalled()
   expect(navigation.push).not.toHaveBeenCalled()
   expect(receipt.text()).toContain('文件已开始下载')
   expect(receipt.find('button').exists()).toBe(false)
  } finally {
   page.unmount()
  }
 })
 it('clears the spinner and ignores candidates returned after the permission version changes', async () => {
  let finish!: (value: unknown) => void
  api.allowed = ['demo-usage-update']
  api.list.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
  const page = render(); await flush()
  const table = () => page.get('[data-testid="demo-rows"]')
  expect(table().attributes('aria-busy')).toBe('true')
  api.allowed = []
  api.user.value = { ...api.user.value, permissionsVersion: 'revoked' }; await flush()
  expect(table().attributes('aria-busy')).toBe('false')
  finish({ records: [record('27')], total: 1 }); await flush()
  expect(table().attributes('data-count')).toBe('0')
  expect(api.list).toHaveBeenCalledTimes(1)
  page.unmount()
 })
 it('does not offer batch deletion on an empty page', async () => {
  const page = render()
  await flush()
  expect(page.text()).not.toContain('批量删除')
  expect(api.clear).not.toHaveBeenCalled()
  page.unmount()
 })

 it('limits platform deletion controls to platform records', async () => {
  api.platform = true
  api.scope = null
  const platformRow = record('42')
  const tenantRow = { ...record('43'), recordTenantId: '11' }
  api.list.mockResolvedValue({ records: [platformRow, tenantRow], total: 2 })
  const page = render()
  await flush()
  const selection = page.findComponent({ name: 'DemoRowsStub' }).props('rowSelection')
  expect(selection.getCheckboxProps(platformRow).disabled).toBe(false)
  expect(selection.getCheckboxProps(tenantRow).disabled).toBe(true)
  expect(page.findAll('button').filter(button => button.text() === '删除')).toHaveLength(1)
  page.unmount()
 })

 it('confirms single deletion from the row action', async () => {
  const target = record('42')
  api.allowed = ['demo-usage-view', 'demo-usage-delete']
  api.list.mockResolvedValue({ records: [target], total: 1 })
  api.remove.mockResolvedValue({})
  const confirm = vi.spyOn(Modal, 'confirm').mockImplementation(() => ({ destroy: vi.fn(), update: vi.fn() }) as any)
  const page = render()
  await flush()
  await page.findAll('button').find(button => button.text() === '删除')!.trigger('click')
  expect(api.remove).not.toHaveBeenCalled()
  await confirm.mock.calls[0]![0].onOk?.()
  expect(api.remove).toHaveBeenCalledWith(target, expect.any(String))
  expect(api.clear).not.toHaveBeenCalled()
  page.unmount()
  confirm.mockRestore()
 })

 it('submits only the selected records with their exact IDs and revisions', async () => {
  const targets = [record('9007199254740993'), record('9007199254740994')]
  api.list.mockResolvedValue({ records: [...targets, record('9007199254740995')], total: 3 })
  api.clear.mockResolvedValue({})
  const confirm = vi.spyOn(Modal, 'confirm').mockImplementation(() => ({ destroy: vi.fn(), update: vi.fn() }) as any)
  const page = render()
  await flush()
  page.findComponent({ name: 'DemoRowsStub' }).props('rowSelection').onChange(targets.map(row => row.id))
  await flush()
  await page.findAll('button').find(button => button.text() === '批量删除 (2)')!.trigger('click')
  const confirmation = confirm.mock.calls[0]![0] as any
  expect(confirmation.content).toContain('9007199254740993')
  expect(confirmation.content).not.toContain('9007199254740995')
  expect(api.clear).not.toHaveBeenCalled()
  await confirmation.onOk()
  expect(api.clear).toHaveBeenCalledWith(targets, expect.stringMatching(/^[a-f0-9-]{36}$/))
  expect(page.text()).not.toContain('批量删除')
  page.unmount()
  confirm.mockRestore()
 })
 it('rejects submitting a generation form opened under a different scope', async () => { const page = render(); await flush(); await page.findAll('button').find(b => b.text().includes('生成测试数据'))!.trigger('click'); api.scope = '2'; await page.get('.generation-drawer-footer button:last-child').trigger('click'); await flush(); expect(api.generate).not.toHaveBeenCalled(); page.unmount() })
 it('shows only explicit demo presentation selections without generation or export fallback', async () => {
  api.allowed = ['demo-usage-create', 'demo-usage-update', 'demo-usage-delete', 'demo-usage-view']
  const page = render(); await flush()
  const buttons = page.findAll('button').map(b => b.text())
  expect(buttons.some(t => t === '新建')).toBe(true)
  expect(buttons.some(t => t.includes('生成测试数据'))).toBe(false)
  expect(page.findComponent({ name: 'DemoRowsStub' }).props('rowSelection')).toBeUndefined()
  expect(buttons.some(t => t.includes('导出当前页') || t.includes('导出全部'))).toBe(false)
  page.unmount()
 })
 it('offers no mutation or export controls when the projection denies all selections', async () => {
  api.allowed = []; const page = render(); await flush()
  expect(api.list).not.toHaveBeenCalled()
  expect(page.findAll('button').some(b => b.text() === '新建' || b.text().includes('生成测试数据') || b.text().includes('导出当前页'))).toBe(false)
  page.unmount()
 })
 it('retains an open draft when the principal is refreshed without an identity or authorization change', async () => {
  const page = render(); await flush()
  await page.findAll('button').find(b => b.text() === '新建')!.trigger('click'); await flush()
  expect(page.findAll('button').some(b => b.text() === '保存')).toBe(true)
  api.user.value = { ...api.user.value }; await flush()
  expect(page.findAll('button').some(b => b.text() === '保存')).toBe(true)
  api.user.value = { ...api.user.value, permissionsVersion: 'p2' }; await flush()
  expect(page.findAll('button').some(b => b.text() === '保存')).toBe(false)
  page.unmount()
 })
 it('hides unreadable form fields and sends only explicitly writable fields without hidden defaults', async () => {
  api.edit.mockResolvedValue({ ...record('8'), productName: 'Read only', fieldAccess: { readable: ['productName','description'], writable: ['description'] }, description: 'Before' })
  api.list.mockResolvedValue({records:[{...record('8'),fieldAccess:{readable:['productName','description'],writable:['description']}}],total:1})
  const page = render(); await flush()
  await page.findAll('button').find(button => button.text() === '编辑')!.trigger('click'); await flush()
  expect(page.find('[label="金额"]').exists()).toBe(false)
  expect(page.find('[label="产品名称"] input').attributes('disabled')).toBeDefined()
  await page.get('textarea').setValue('After')
  await page.findAll('button').find(button => button.text() === '保存')!.trigger('click'); await flush()
  expect(api.update.mock.calls[0]![1].definition).toEqual({ description: 'After' })
  expect(api.update.mock.calls[0]![1].definition).not.toHaveProperty('productCode')
  expect(api.update.mock.calls[0]![1].definition).not.toHaveProperty('metadata')
  page.unmount()
 })

 async function openCreateDrawer() {
  const page = render(); await flush()
  await page.findAll('button').find(button => button.text() === '新建')!.trigger('click'); await flush()
  return page
 }
 async function openCreate() {
  const page = await openCreateDrawer()
  await page.findAll('[label="产品编码"] input').at(-1)!.setValue('E2E_FIELD_CREATE')
  await page.get('[label="产品名称"] input').setValue('Field test')
  await page.get('[label="单位"] input').setValue('COUNT')
  for (const label of ['用量数量','单价','金额']) await page.get(`[label="${label}"] input`).setValue('1')
  return page
 }
 async function save(page: ReturnType<typeof render>) {
  await page.findAll('button').find(button => button.text() === '保存')!.trigger('click'); await flush()
 }
 const required = ['usageDate','productCode','productName','planTier','unit','usageQty','unitPrice','amount','currency','billable','status']
 it('clears stale rows and keeps a confirmed create when its list refresh is denied', async () => {
  api.list.mockResolvedValueOnce({ records: [record('27')], total: 1 })
  const page = await openCreate()
  expect(page.get('[data-testid="demo-rows"]').attributes('data-count')).toBe('1')
  api.list.mockRejectedValueOnce({
   config: { nativeDemoListAfterCreate: true, method: 'get', url: '/demo/export-usage' },
   response: { status: 403, data: { reason: 'NO_COMPLETE_AUTHORIZATION' } },
  })
  await save(page)
  expect(api.create).toHaveBeenCalledTimes(1)
  expect(api.list).toHaveBeenLastCalledWith(expect.objectContaining({ purpose: 'view' }), true)
  expect(page.get('[data-testid="demo-rows"]').attributes('data-count')).toBe('0')
  expect(page.text()).toContain('记录已创建。当前无权查看此列表，无需再次提交。')
  page.unmount()
 })
 it('marks all eleven required fields and keeps a partially filled draft without sending an incomplete command', async () => {
  const page = await openCreateDrawer()
  expect(page.findAll('[required][name]').map(field => field.attributes('name')).sort()).toEqual([...required].sort())
  await page.get('[label="产品名称"] input').setValue('保留这份草稿')
  await page.get('[name="productCode"] input').setValue('   ')
  await save(page)
  expect(api.create).not.toHaveBeenCalled()
  expect(page.findAll('[help="请填写此项"]').map(field => field.attributes('name')).sort()).toEqual(['productCode','unit','usageQty','unitPrice','amount'].sort())
  await page.get('[name="productCode"] input').setValue('FIXED')
  expect(page.get('[name="productCode"]').attributes('help')).toBeUndefined()
  expect((page.get('[label="产品名称"] input').element as HTMLInputElement).value).toBe('保留这份草稿')
  page.unmount()
 })
 it('renders required labels and individual missing-field messages in the actual form component', async () => {
  const page = render(true); await flush()
  await click(page, '新建')
  expect(page.findAll('.ant-form-item-required')).toHaveLength(11)
  await save(page)
  expect(api.create).not.toHaveBeenCalled()
  expect(page.findAll('.ant-form-item-explain-error').map(field => field.text())).toEqual(Array(6).fill('请填写此项'))
  page.unmount()
 })
 it('accepts zero quantity, price, amount and an explicit non-billable choice', async () => {
  const page = await openCreate()
  for (const label of ['用量数量','单价','金额']) await page.get(`[label="${label}"] input`).setValue('0')
  await page.get('[name="billable"] input[type="checkbox"]').setValue(false)
  await save(page)
  expect(api.create.mock.calls[0]?.[0].definition).toMatchObject({ usageQty:0, unitPrice:0, amount:0, billable:false })
  page.unmount()
 })
 it('opens under the verified tenant and submits its exact string ID, even with stale platform login hints', async () => {
  api.scope = '9007199254740993'
  const page = await openCreate()
  expect((page.get('[label="当前查询范围"] input').element as HTMLInputElement).value).toBe('租户 9007199254740993')
  expect((page.get('[label="记录归属"] input').element as HTMLInputElement).value).toBe('租户 9007199254740993')
  await save(page)
  expect(api.create.mock.calls[0]?.[1]).toMatchObject({scopeType:'TENANT', scopeId:'9007199254740993'})
  page.unmount()
 })
 it('discards the old form on a verified scope switch and lets the user open a fresh one', async () => {
  const warning = vi.spyOn(message, 'warning')
  const page = await openCreate()
  try {
   api.scope = '2'
   api.user.value = { ...api.user.value, activeScopeId:'2' }; await flush()
   expect(warning).toHaveBeenCalledWith(expect.stringContaining('重新打开表单'))
   expect(page.find('[label="记录归属"]').exists()).toBe(false)
   expect(api.create).not.toHaveBeenCalled()
   await click(page,'新建')
   expect((page.get('[label="记录归属"] input').element as HTMLInputElement).value).toBe('租户 2')
   expect((page.get('[label="产品名称"] input').element as HTMLInputElement).value).toBe('')
  } finally { page.unmount(); warning.mockRestore() }
 })
 it('copies the exact product filter into an editable new draft', async () => {
  const page = render(); await flush()
  await page.get('[placeholder="请输入产品编码"]').setValue('  FILTERED_PRODUCT  ')
  await click(page,'新建')
  const code = page.get('[name="productCode"] input')
  expect((code.element as HTMLInputElement).value).toBe('FILTERED_PRODUCT')
  expect(code.attributes('disabled')).toBeUndefined()
  await code.setValue('DIFFERENT_PRODUCT')
  expect((page.get('[placeholder="请输入产品编码"]').element as HTMLInputElement).value).toBe('  FILTERED_PRODUCT  ')
  page.unmount()
 })
 it.each([
  [{reason:'NO_COMPLETE_AUTHORIZATION', detail:'当前操作未获得授权'}, '请核对记录归属、产品编码及其他创建条件'],
  [{detail:'拒绝访问: Creation field is not writable'}, '请移除相应的可选信息'],
  [{detail:'拒绝访问: Browser identity or scope changed'}, '请刷新页面，确认作用域后重新打开表单'],
 ])('keeps a denied draft and explains the matching server refusal', async (problem, hint) => {
  api.create.mockRejectedValueOnce({ response:{status:403, data:problem} })
  const page = await openCreate()
  await save(page)
  expect(page.text()).toContain(hint)
  expect((page.get('[label="产品名称"] input').element as HTMLInputElement).value).toBe('Field test')
  expect(api.create).toHaveBeenCalledTimes(1)
  page.unmount()
 })
 it('preserves a credential refusal without claiming a product or field is unauthorized', async () => {
  const denied = 'Authenticated factor predates current strong token state'
  api.create.mockRejectedValueOnce({ response:{status:403, data:{detail:denied}}, message:denied })
  const failure = vi.spyOn(message, 'error')
  const page = await openCreate()
  try {
   await save(page)
   expect(failure).toHaveBeenCalledWith(expect.stringContaining(denied))
   expect(page.text()).not.toMatch(/创建条件|无权写入的字段/)
  } finally { page.unmount(); failure.mockRestore() }
 })
 it('creates with only the eleven required fields when optional information is not selected', async () => {
  const page = await openCreate()
  expect(page.find('[label="优先级（Radio）"]').exists()).toBe(false)
  expect(page.find('[label="主题颜色（ColorPicker）"]').exists()).toBe(false)
  await save(page)
  const definition = api.create.mock.calls[0]![0].definition
  expect(Object.keys(definition).sort()).toEqual([...required].sort())
  expect(definition).toMatchObject({ productCode:'E2E_FIELD_CREATE', productName:'Field test', usageQty:1, unitPrice:1, amount:1, currency:'CNY', billable:true })
  expect(definition).not.toHaveProperty('metadata')
  page.unmount()
 })
 it('submits explicitly selected optional fields with the same values shown in their controls', async () => {
  const page = await openCreate()
  await page.get('[data-testid="create-optional-fields"]').setValue(['description','themeColor','qualityScore'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Explicit optional content')
  expect((page.get('[label="主题颜色（ColorPicker）"] input').element as HTMLInputElement).value).toBe('#1890ff')
  expect((page.get('[label="质量评分（Rate）"] input').element as HTMLInputElement).value).toBe('0')
  await save(page)
  const definition = api.create.mock.calls[0]![0].definition
  expect(Object.keys(definition).sort()).toEqual([...required,'description','themeColor','qualityScore'].sort())
  expect(definition).toMatchObject({ description:'Explicit optional content', themeColor:'#1890ff', qualityScore:0 })
  page.unmount()
 })
 it('keeps explicitly cleared optional fields including grouped nulls in the create request', async () => {
  const page = await openCreate()
  await page.get('[data-testid="create-optional-fields"]').setValue(['taxRate','apiKey','dateRange','timeRange','minValue'])
  await page.get('[label="税率"] input').setValue('0.2')
  await page.get('[label="税率"] input').setValue('')
  await page.get('[label="API密钥（Input.Password）"] input').setValue('Not a credential')
  await page.get('[label="API密钥（Input.Password）"] input').setValue('')
  await page.get('[label="日期范围（RangePicker）"] button').trigger('click')
  await page.get('[label="时间范围"] button').trigger('click')
  await page.findAll('[label="数值范围"] input')[0]!.setValue('4')
  await page.findAll('[label="数值范围"] input')[0]!.setValue('')
  await save(page)
  expect(api.create.mock.calls[0]![0].definition).toMatchObject({ taxRate:null, apiKey:'', startDate:null, endDate:null, startTime:null, endTime:null, minValue:null, maxValue:null })
  page.unmount()
 })
 it('omits optional information after it is deselected and resets selections for a new create draft', async () => {
  const page = await openCreate()
  await page.get('[data-testid="create-optional-fields"]').setValue(['description','minValue'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Do not save')
  await page.get('[data-testid="create-optional-fields"]').setValue([])
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  expect(page.find('[label="数值范围"]').exists()).toBe(false)
  await save(page)
  expect(Object.keys(api.create.mock.calls[0]![0].definition).sort()).toEqual([...required].sort())
  await page.findAll('button').find(button => button.text() === '新建')!.trigger('click'); await flush()
  await page.get('[data-testid="create-optional-fields"]').setValue(['description'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Cancelled draft')
  await page.findAll('button').find(button => button.text() === '取消')!.trigger('click'); await flush()
  await page.findAll('button').find(button => button.text() === '新建')!.trigger('click'); await flush()
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  page.unmount()
 })
 it('retains selected optional content after a denied create without auto-submitting or clearing the draft', async () => {
  api.create.mockRejectedValueOnce({ response:{status:403}, message:'Field write denied' })
  const page = await openCreate()
  await page.get('[data-testid="create-optional-fields"]').setValue(['description'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Keep this draft')
  await save(page)
  expect(api.create).toHaveBeenCalledTimes(1)
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Keep this draft')
  expect((page.findAll('[label="产品编码"] input').at(-1)!.element as HTMLInputElement).value).toBe('E2E_FIELD_CREATE')
  expect(page.findAll('button').some(button => button.text() === '保存')).toBe(true)
  await flush(); expect(api.create).toHaveBeenCalledTimes(1)
  await save(page)
  expect(api.create).toHaveBeenCalledTimes(2)
  expect(api.create.mock.calls[1]![0]).toEqual(api.create.mock.calls[0]![0])
  page.unmount()
 })
 it('keeps an edited draft after an unknown commit and confirms only the original command manually', async () => {
  api.create.mockImplementationOnce(async (_data,_preview,session)=>{session.attempt={phase:'unknown',commandId:'original',input:{definition:{description:'Original'}}};throw new Error('timeout')})
  const page=await openCreate()
  await page.get('[data-testid="create-optional-fields"]').setValue(['description'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Original')
  await save(page)
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('New unsaved draft')
  expect(page.findAll('button').find(button=>button.text()==='保存')!.attributes('disabled')).toBeDefined()
  await page.findAll('button').find(button=>button.text()==='保留草稿并返回')!.trigger('click');await flush()
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  await page.findAll('button').find(button=>button.text()==='返回保存草稿')!.trigger('click');await flush()
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('New unsaved draft')
  await page.get('[data-testid="drawer-dismiss"]').trigger('click');await flush()
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  await page.findAll('button').find(button=>button.text()==='新建')!.trigger('click');await flush()
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  await page.findAll('button').find(button=>button.text()==='返回保存草稿')!.trigger('click');await flush()
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('New unsaved draft')
  api.retry.mockImplementationOnce(async session=>{expect(session.attempt.input.definition.description).toBe('Original');session.attempt.phase='succeeded';return {status:'APPLIED',mutation:{affectedIds:['41']}}})
  await page.findAll('button').find(button=>button.text()==='检查保存结果')!.trigger('click');await flush()
  expect(api.create).toHaveBeenCalledTimes(1);expect(api.retry).toHaveBeenCalledTimes(1)
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('New unsaved draft')
  expect(page.findAll('button').some(button=>button.text()==='保存')).toBe(false)
  page.unmount()
 })
 it('prevents a second save and form edits while the first submission is in flight', async () => {
  let finish!: (value: unknown)=>void
  api.create.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  const page=await openCreate()
  await page.findAll('button').find(button=>button.text()==='保存')!.trigger('click');await flush()
  expect(page.findAll('button').find(button=>button.text()==='保存')!.attributes('disabled')).toBeDefined()
  expect(page.findAll('[label="产品编码"] input').at(-1)!.attributes('disabled')).toBeDefined()
  expect(page.get('[data-testid="create-optional-fields"]').attributes('disabled')).toBeDefined()
  await page.get('[data-testid="drawer-dismiss"]').trigger('click');await flush()
  expect(page.find('[data-testid="create-optional-fields"]').exists()).toBe(true)
  await page.findAll('button').find(button=>button.text()==='保存')!.trigger('click');await flush()
  expect(api.create).toHaveBeenCalledTimes(1)
  finish({});await flush();page.unmount()
 })
 it('allows an idle draft to close using the drawer update-open then close event sequence',async()=>{
  const page=await openCreate()
  await page.get('[data-testid="drawer-dismiss"]').trigger('click');await flush()
  expect(page.find('[data-testid="create-optional-fields"]').exists()).toBe(false)
  expect(api.create).not.toHaveBeenCalled();page.unmount()
 })

 it('reloads only a pending result and blocks a new draft until it is terminal',async()=>{
  api.restore.mockImplementationOnce((session: any)=>{session.pending={commandId:'original',verb:'create',context:stamp()};return true})
  api.retry.mockResolvedValueOnce({status:'UNKNOWN',mutation:null})
  const page=render();await flush();await flush()
  expect(api.retry).toHaveBeenCalledTimes(1);expect(api.create).not.toHaveBeenCalled();expect(api.update).not.toHaveBeenCalled()
  await page.findAll('button').find(button=>button.text()==='新建')!.trigger('click');await flush()
  expect(page.findAll('button').some(button=>button.text()==='保存')).toBe(false)
  api.retry.mockImplementationOnce(async(session:any)=>{session.pending=undefined;return {status:'NOT_APPLIED_FINAL',mutation:null}})
  await page.findAll('button').find(button=>button.text()==='检查保存结果')!.trigger('click');await flush()
  expect(api.create).not.toHaveBeenCalled()
  await page.findAll('button').find(button=>button.text()==='新建')!.trigger('click');await flush()
  expect(page.findAll('button').some(button=>button.text()==='保存')).toBe(true);page.unmount()
 })
 it('keeps recovery blocked when reading persistent command IDs fails',async()=>{
  api.restore.mockImplementation(()=>{throw new Error('Storage unavailable')})
  const page=render();await flush();await page.findAll('button').find(button=>button.text()==='新建')!.trigger('click');await flush()
  expect(page.text()).toContain('无法读取待确认命令');expect(api.retry).not.toHaveBeenCalled();expect(api.create).not.toHaveBeenCalled()
  expect(page.findAll('button').some(button=>button.text()==='保存')).toBe(false);page.unmount()
 })

 async function click(page: ReturnType<typeof render>, text: string, index = 0) {
  await page.findAll('button').filter(button => button.text() === text)[index]!.trigger('click'); await flush()
 }
 function readable(id: string, description: string) {
  return { ...record(id), description, fieldAccess: { readable: ['productName','description'], writable: ['description'] } }
 }
 it('keeps a denied pending update separate from independent viewing and restores its original revision and draft', async () => {
  api.list.mockResolvedValue({ records:[readable('8','Before'),readable('9','Other')], total:2 })
  api.edit.mockResolvedValue({ ...readable('8','Before'), revision:'4' })
  api.view.mockResolvedValue({ ...readable('9','Current read only'), revision:'12', productName:'Other record' })
  let originalSession: any
  api.update.mockImplementationOnce(async (_id,data,preview,session) => {
   originalSession=session; session.pending={commandId:data.commandId,verb:'update',context:preview}
   session.attempt={phase:'unknown',commandId:data.commandId,input:{id:'8',expectedRevision:'4',definition:data.definition}}
   throw new Error('Commit response lost')
  })
  api.retry.mockRejectedValueOnce({response:{status:403},message:'Current update permission withdrawn'})
  const page=render();await flush();await click(page,'编辑')
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Original edit draft');await save(page)
  await click(page,'检查保存结果');expect(originalSession.pending).toBeDefined()
  const originalCommand=api.update.mock.calls[0]![1].commandId, originalContext=api.update.mock.calls[0]![2]
  await page.get('[data-testid="drawer-dismiss"]').trigger('click');await flush()
  await click(page,'查看详情',1)
  expect(api.view).toHaveBeenCalledWith('9')
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Current read only')
  expect(page.get('[label="描述信息（TextArea）"] textarea').attributes('disabled')).toBeDefined()
  expect(page.findAll('button').some(button=>button.text()==='保存')).toBe(false)
  await click(page,'关闭');await click(page,'新建');await click(page,'编辑',1)
  expect(api.edit).toHaveBeenCalledTimes(1);expect(api.create).not.toHaveBeenCalled();expect(api.update).toHaveBeenCalledTimes(1)
  await click(page,'返回保存草稿')
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Original edit draft')
  expect(page.findAll('button').find(button=>button.text()==='保存')!.attributes('disabled')).toBeDefined()
  expect(originalSession.pending.commandId).toBe(originalCommand)
  api.retry.mockImplementationOnce(async session=>{session.pending=undefined;session.attempt.phase='rejected';return {status:'NOT_APPLIED_FINAL'}})
  await click(page,'检查保存结果');expect(api.update).toHaveBeenCalledTimes(1)
  api.update.mockResolvedValueOnce({});await save(page)
  expect(api.update.mock.calls[1]!.slice(0,3)).toEqual(['8',{commandId:originalCommand,expectedRevision:'4',definition:{description:'Original edit draft'}},originalContext])
  page.unmount()
 })
 it('preserves selected optional create content across viewing while the original result remains unknown', async () => {
  api.list.mockResolvedValue({records:[readable('9','Existing')],total:1})
  api.view.mockResolvedValue(readable('9','Independent view'))
  api.create.mockImplementationOnce(async (data,preview,session)=>{session.pending={commandId:data.commandId,verb:'create',context:preview};session.attempt={phase:'unknown',commandId:data.commandId};throw new Error('timeout')})
  const page=await openCreate();await page.get('[data-testid="create-optional-fields"]').setValue(['description','themeColor'])
  await page.get('[label="描述信息（TextArea）"] textarea').setValue('Private draft');await save(page)
  await click(page,'保留草稿并返回');await click(page,'查看详情');await click(page,'返回保存草稿')
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Private draft')
  expect(Array.from((page.get('[data-testid="create-optional-fields"]').element as HTMLSelectElement).selectedOptions).map(option=>option.value)).toEqual(['description','themeColor'])
  expect((page.findAll('[label="产品编码"] input').at(-1)!.element as HTMLInputElement).value).toBe('E2E_FIELD_CREATE')
  expect(api.create).toHaveBeenCalledTimes(1);expect(api.update).not.toHaveBeenCalled();page.unmount()
 })
 it('connects all three approval rounds in one graph with expandable nodes', async () => {
  api.list.mockResolvedValue({records:[{...readable('9','审批验收单据'), documentStatus:'APPROVED'}],total:1})
  api.view.mockResolvedValue({
   ...readable('9','审批验收单据'), documentStatus:'APPROVED',
   documentHistory:[
    {transition:'APPROVE', actorId:'9', occurredAt:'2026-12-08T10:04:00', reason:null},
    {transition:'SUBMIT', actorId:'7', actorDisplayName:'测试申请人', occurredAt:'2026-12-08T10:03:00', reason:null, workflowInstanceId:'test-round-three'},
    {transition:'RETURN', actorId:'9', actorDisplayName:'测试审批人', occurredAt:'2026-12-08T10:02:00', reason:'请核对用量'},
    {transition:'SUBMIT', actorId:'7', occurredAt:'2026-12-08T10:01:00', reason:null, workflowInstanceId:'test-round-two'},
    {transition:'WITHDRAW', actorId:'7', occurredAt:'2026-12-08T09:59:00', reason:null},
    {transition:'SUBMIT', actorId:'7', occurredAt:'2026-12-08T09:58:00', reason:null},
   ],
  })
  api.diagram.mockResolvedValueOnce({ bpmnXml: '<definitions/>', processDefinitionId: 'approval:2:1', version: 2 })
  const page=render();await flush();await click(page,'查看详情')
  expect(page.find('[aria-label="审批流转历史"]').exists()).toBe(false)
  await click(page,'关闭')
  await click(page,'查看审批')
  expect(page.find('[label="描述信息（TextArea）"] textarea').exists()).toBe(false)
  expect(api.diagram).toHaveBeenCalledWith('9', 'test-round-three')
  const current = page.get('[aria-label="当前使用的 BPMN 流程"]')
  expect(current.text()).toContain('第 3 轮 · 流程版本 2')
  expect(current.text()).toContain('提交人：测试申请人')
  const graph = page.get('[aria-label="单据审批流程图"]')
  expect(Boolean(current.element.compareDocumentPosition(graph.element) & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true)
  expect(graph.find('select').exists()).toBe(false)
  const pathNodes = graph.findAll('ol > li')
  expect(pathNodes[0]?.text()).toBe('开始')
  expect(pathNodes.at(-1)?.text()).toBe('办结')
  expect(graph.findAll('.document-flow-terminal')).toHaveLength(2)
  expect(graph.findAll('.document-flow-round').map(label => label.text())).toEqual([
   '第 1 轮审批', '第 2 轮审批', '第 3 轮审批',
  ])
  expect(graph.findAll('summary strong').map(label => label.text())).toEqual([
   '提交审核', '撤回并结束本轮', '重新提交审核', '驳回并退回', '重新提交审核', '批准并办结',
  ])
  const timeline = page.get('[aria-label="单据审批历史"]')
  const panels = page.get('[aria-label="审批流转历史"]').findAll(':scope > section')
  expect(panels.map(panel => panel.attributes('aria-label'))).toEqual([
   '当前使用的 BPMN 流程', '单据审批流程', '单据审批历史',
  ])
  expect(panels[1]?.find('[aria-label="单据审批流程图"]').exists()).toBe(true)
  expect(timeline.findAll('li strong').map(event => event.text())).toEqual([
   '提交审核', '撤回并结束本轮', '重新提交审核', '驳回并退回', '重新提交审核', '批准并办结',
  ])
  const returnedEvent = timeline.get('[data-transition="RETURN"]')
  expect(returnedEvent.text()).toContain('第 2 轮')
  expect(returnedEvent.text()).toContain('测试审批人')
  expect(returnedEvent.text()).toContain('退回原因：请核对用量')
  expect(returnedEvent.get('time').attributes('datetime')).toBe('2026-12-08T10:02:00')
  const returnNode = graph.get('[data-transition="RETURN"] details')
  expect(graph.findAll('details[open]')).toHaveLength(graph.findAll('details').length)
  expect(returnNode.get('dl').text()).toContain('审批人 · 测试审批人')
  expect(graph.findAll('.document-flow-arrow').map(arrow => arrow.text())).toEqual([
   '↓ 申请人撤回', '↓ 重新提交', '↓ 驳回', '↓ 重新提交', '↓ 批准',
  ])
  expect(returnNode.find('button').exists()).toBe(false)
  await returnNode.get('summary').trigger('click')
  await flush()
  expect(graph.findAll('[aria-current="true"]')).toHaveLength(1)
  expect(returnNode.attributes('aria-current')).toBe('true')
  expect(timeline.findAll('[aria-current="true"]')).toHaveLength(1)
  expect(returnedEvent.attributes('aria-current')).toBe('true')
  await flushPromises()
  const bpmn = page.getComponent({ name: 'ApprovalBpmnPreview' })
  expect(bpmn.props('selectedTransition')).toBe('RETURN')
  bpmn.vm.$emit('select', 'APPROVE')
  await flush()
  expect(timeline.get('[data-transition="APPROVE"]').attributes('aria-current')).toBe('true')
  expect(graph.get('[data-transition="APPROVE"] details').attributes('aria-current')).toBe('true')
  expect(api.diagram).not.toHaveBeenCalledWith('9', 'test-round-two')
  expect(returnNode.get('time').attributes('datetime')).toBe('2026-12-08T10:02:00')
  expect(returnNode.get('dl').text()).toContain('请核对用量')
  expect(page.findAll('button').some(button => button.text() === '保存')).toBe(false)
  page.unmount()
 })
 it('shows the bound BPMN for an opened document before submission', async () => {
  const sample = readable('9','单据开立验收')
  api.list.mockResolvedValue({ records:[sample], total:1 })
  api.view.mockResolvedValue({
   ...sample, documentHistory:[{
    transition:'OPEN_DOCUMENT', actorId:'7', occurredAt:'2026-12-08T10:01:00',
    reason:null, workflowInstanceId:'lifecycle-one',
   }],
  })
  api.diagram.mockResolvedValueOnce({ bpmnXml:'<definitions/>', processDefinitionId:'approval:2:1', version:2 })
  const page = render(); await flush(); await click(page,'查看审批')
  expect(api.diagram).toHaveBeenCalledWith('9','lifecycle-one')
  expect(page.get('[aria-label="当前使用的 BPMN 流程"]').text()).toContain('尚未提交 · 流程版本 2')
  const graph = page.get('[aria-label="单据审批流程图"]')
  expect(graph.get('summary').text()).toContain('开立单据')
  expect(graph.find('.document-flow-end').exists()).toBe(false)
  expect(graph.find('.document-flow-round').exists()).toBe(false)
  page.unmount()
 })
 it.each([
  ['PENDING_REVIEW', null, '待审核'],
  ['RETURNED', 'RETURN', '退回申请人'],
  ['OPEN', 'WITHDRAW', '开立'],
 ])('shows the current %s endpoint without a final completion node', async (documentStatus, outcome, lastState) => {
  const sample = { ...readable('9','审批验收单据'), documentStatus }
  const submit = { transition:'SUBMIT', actorId:'7', occurredAt:'2026-12-08T10:01:00', reason:null }
  api.list.mockResolvedValue({ records:[sample], total:1 })
  api.view.mockResolvedValue({
   ...sample, documentHistory: outcome
    ? [{ transition:outcome, actorId:'9', occurredAt:'2026-12-08T10:02:00', reason:null }, submit]
    : [submit],
  })
  const page = render(); await flush(); await click(page,'查看审批')
  const graph = page.get('[aria-label="单据审批流程图"]')
  expect(graph.get('.document-flow-start').text()).toBe('开始')
  expect(graph.find('.document-flow-end').exists()).toBe(false)
  expect(graph.findAll('.document-flow-status').at(-1)?.text()).toBe(lastState)
  page.unmount()
 })
 it('allows independent view after reload and result 403 without clearing the persisted pending command', async () => {
  const pending={commandId:'original',verb:'update',context:stamp()}
  api.restore.mockImplementation((session:any)=>{session.pending=pending;return true})
  api.retry.mockRejectedValue({response:{status:403},message:'Update denied'})
  api.list.mockResolvedValue({records:[readable('9','Existing')],total:1});api.view.mockResolvedValue(readable('9','Still readable'))
  const page=render();await flush();await flush()
  expect(page.text()).toContain('当前权限无法确认原保存结果，待确认记录已保留。')
  await click(page,'查看详情')
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Still readable')
  await click(page,'关闭');await click(page,'新建');await click(page,'编辑')
  expect(page.findAll('button').some(button=>button.text()==='保存'||button.text()==='返回保存草稿')).toBe(false)
  expect(api.create).not.toHaveBeenCalled();expect(api.edit).not.toHaveBeenCalled()
  expect(api.retry.mock.calls[0]![0].pending).toEqual(pending);page.unmount()
 })
 it('keeps independent view and close usable while a result query is still in flight', async () => {
  let finish!: (value:unknown)=>void
  api.restore.mockImplementationOnce((session:any)=>{session.pending={commandId:'original',verb:'update',context:stamp()};return true})
  api.retry.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  api.list.mockResolvedValue({records:[readable('9','Existing')],total:1});api.view.mockResolvedValue(readable('9','Available during result query'))
  const page=render();await flush();await click(page,'查看详情')
  expect(api.view).toHaveBeenCalledWith('9')
  expect((page.get('[label="描述信息（TextArea）"] textarea').element as HTMLTextAreaElement).value).toBe('Available during result query')
  await page.get('[data-testid="drawer-dismiss"]').trigger('click');await flush()
  expect(page.find('[data-testid="drawer-dismiss"]').exists()).toBe(false)
  await click(page,'新建');await click(page,'编辑')
  expect(api.create).not.toHaveBeenCalled();expect(api.edit).not.toHaveBeenCalled();expect(api.update).not.toHaveBeenCalled()
  finish({status:'UNKNOWN'});await flush()
  expect(api.retry.mock.calls[0]![0].pending.commandId).toBe('original');page.unmount()
 })
 it('drops parked contents and late detail responses on scope change while retaining the previous owner pending marker', async () => {
  api.list.mockResolvedValue({records:[readable('9','Existing')],total:1})
  let pending:any, finish!: (value:unknown)=>void
  api.create.mockImplementationOnce(async(data,preview,session)=>{pending={commandId:data.commandId,verb:'create',context:preview};session.pending=pending;session.attempt={phase:'unknown'};throw new Error('timeout')})
  api.restore.mockImplementation((session:any)=>{if(pending?.context.scopeId===api.scope)session.pending=pending;return !!session.pending})
  api.view.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  const page=await openCreate();await save(page);await click(page,'保留草稿并返回');await click(page,'查看详情')
  api.scope='2';api.user.value={...api.user.value,activeScopeId:'2'};await flush()
  finish(readable('9','Late private row'));await flush()
  expect(page.find('[data-testid="drawer-dismiss"]').exists()).toBe(false)
  expect(page.findAll('button').some(button=>button.text()==='返回保存草稿')).toBe(false)
  expect(pending.context.scopeId).toBe('1');expect(pending.commandId).toBe(api.create.mock.calls[0]![0].commandId)
  await click(page,'新建')
  expect((page.findAll('[label="产品编码"] input').at(-1)!.element as HTMLInputElement).value).toBe('')
  expect(page.find('[label="描述信息（TextArea）"]').exists()).toBe(false)
  page.unmount()
 })
 it('ignores an older detail response after the user explicitly opens another drawer intent', async () => {
  api.list.mockResolvedValue({records:[readable('9','Existing')],total:1})
  let finish!: (value:unknown)=>void;api.view.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  const page=render();await flush();await click(page,'查看详情');await click(page,'新建')
  await page.get('[label="产品名称"] input').setValue('New intent')
  finish(readable('9','Late read'));await flush()
  expect((page.get('[label="产品名称"] input').element as HTMLInputElement).value).toBe('New intent')
  expect(page.find('[data-testid="create-optional-fields"]').exists()).toBe(true);page.unmount()
 })
 it('does not let an old actor result response close or mark a new actor draft as successful', async () => {
  let finish!: (value:unknown)=>void
  api.restore.mockImplementationOnce((session:any)=>{session.pending={commandId:'original',verb:'update',context:stamp()};return true})
  api.retry.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  const page=render();await flush();api.user.value={...api.user.value,userId:'8'};await flush()
  await click(page,'新建');await page.get('[label="产品名称"] input').setValue('Other actor draft')
  finish({status:'APPLIED',mutation:{affectedIds:['9']}});await flush()
  expect((page.get('[label="产品名称"] input').element as HTMLInputElement).value).toBe('Other actor draft')
  expect(page.findAll('button').find(button=>button.text()==='保存')!.attributes('disabled')).toBeUndefined()
  expect(api.create).not.toHaveBeenCalled();page.unmount()
 })

 it.each([[0, '后台私有数据已清理'], ['0', '后台私有数据已清理'], [2, '后台尚有 2 条私有数据待清理'], [null, '后台清理结果尚未确认']])('shows terminal private cleanup evidence %s without sending cleanup writes',async(privateRowsRemaining,expected)=>{
  api.generate.mockResolvedValue({jobId:'12345678-1234-1234-1234-123456789abc',revision:'4',status:'FAILED',privateRowsRemaining,
    cleanupState:privateRowsRemaining===2?'BLOCKED':'READY',preview:stamp()})
  const page=render();await flush();await page.findAll('button').find(b=>b.text().includes('生成测试数据'))!.trigger('click');await flush()
  await page.get('.generation-drawer-footer button:last-child').trigger('click');await flush()
  expect(page.get('[data-testid="generation-cleanup-status"]').text()).toContain(expected)
  expect(page.text().includes('后台清理已阻断，不会自动重试')).toBe(privateRowsRemaining===2)
  expect(api.recovery).not.toHaveBeenCalled();page.unmount()
 })
 async function blockedGeneration() {
  api.generate.mockResolvedValue({jobId:'12345678-1234-1234-1234-123456789abc',revision:'4',status:'PENDING',dispatchState:'BLOCKED',dispatchRevision:'2',retryEligible:true,preview:stamp()})
  const page=render();await flush();await page.findAll('button').find(b=>b.text().includes('生成测试数据'))!.trigger('click');await flush()
  await page.get('.generation-drawer-footer button:last-child').trigger('click');await flush();return page
 }
 it('keeps verification draft and waits for another manual recovery click',async()=>{
  api.recovery.mockImplementationOnce(async draft=>{draft.phase='verification';throw new Error('verify')})
  const page=await blockedGeneration();await page.findAll('button').find(b=>b.text()==='恢复原任务')!.trigger('click');await flush()
  const draft=api.recovery.mock.calls[0]![0];expect(api.recovery).toHaveBeenCalledOnce();expect(api.status).not.toHaveBeenCalled()
  api.recovery.mockImplementationOnce(async d=>{d.phase='succeeded'});api.status.mockResolvedValue({...draft.receipt,dispatchState:'READY',retryEligible:false})
  await page.findAll('button').find(b=>b.text()==='恢复原任务')!.trigger('click');await flush()
  expect(api.recovery.mock.calls[1]![0]).toBe(draft);page.unmount()
 })
 it('preserves unknown recovery lock across read failures and successful GET refresh',async()=>{
  api.recovery.mockImplementationOnce(async draft=>{draft.phase='unknown';throw new Error('timeout')})
  const page=await blockedGeneration();await page.findAll('button').find(b=>b.text()==='恢复原任务')!.trigger('click');await flush()
  api.status.mockRejectedValueOnce(new Error('read failed'))
  await page.findAll('button').find(b=>b.text()==='查看生成进度')!.trigger('click');await flush()
  api.status.mockResolvedValue(api.recovery.mock.calls[0]![0].receipt)
  await page.findAll('button').find(b=>b.text()==='查看生成进度')!.trigger('click');await flush()
  expect(api.status).toHaveBeenCalledTimes(2);expect(page.findAll('button').find(b=>b.text()==='恢复原任务')!.attributes('disabled')).toBeDefined();expect(api.recovery).toHaveBeenCalledOnce();page.unmount()
 })

 it.each(['rejected','verification'])('requires a fresh manual confirmation after %s draft refresh',async phase=>{
  api.recovery.mockImplementationOnce(async draft=>{draft.phase=phase;throw new Error('refused')})
  const page=await blockedGeneration();await page.findAll('button').find(b=>b.text()==='恢复原任务')!.trigger('click');await flush()
  const original=api.recovery.mock.calls[0]![0]
  api.status.mockResolvedValue({...original.receipt,dispatchRevision:'3'})
  await page.findAll('button').find(b=>b.text()==='查看生成进度')!.trigger('click');await flush();expect(api.recovery).toHaveBeenCalledOnce()
  api.recovery.mockImplementationOnce(async draft=>{draft.phase='verification';throw new Error('verify')})
  await page.findAll('button').find(b=>b.text()==='恢复原任务')!.trigger('click');await flush()
  expect(api.recovery.mock.calls[1]![0].commandId).not.toBe(original.commandId)
  expect(api.recovery.mock.calls[1]![0].receipt.dispatchRevision).toBe('3');page.unmount()
 })

})
