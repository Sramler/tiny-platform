import { beforeEach, describe, expect, it, vi } from 'vitest'
const state = vi.hoisted(() => ({ user: { value: null as any }, get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: state.user }) }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: { get: state.get, post: state.post, put: state.put, delete: state.delete }, isNativeDemoDraftRejection: (error: any, url: string) => error?.confirmedRejectedUrl === url }))
import { submitGenerationRetry, type GenerationRetryDraft, retryDemoUsageGeneration, nativeDemoContext, demoExportUsageList, getDemoExportUsage, getDemoExportUsageForEdit, bulkDeleteDemoExportUsage, createDemoExportUsage, updateDemoExportUsage, checkNativeDemoWriteResult, restoreNativeDemoPending, type NativeDemoWriteSession, type DemoExportUsage, type DemoUsageDefinition } from './demoExportUsage'
const command = '12345678-1234-1234-1234-123456789abc', previewId = '22345678-1234-1234-1234-123456789abc'
const prepared = (verb: string) => ({ previewId, commandId: command, verb, inputHash: 'a'.repeat(64), sourceHash: 'b'.repeat(64), releaseEpoch: '9' })
describe('native demo immutable confirmation and held context', () => {
 beforeEach(() => { vi.resetAllMocks(); sessionStorage.clear(); state.user.value = { id: '7', activeScopeType: 'TENANT', activeScopeId: '11', activeTenantId: '11', permissionsVersion: 'pv-1' } })
 it('requests editable candidates only through the dedicated edit endpoint', async () => {
  state.get.mockResolvedValue({ total: 0, rows: [] })
  await demoExportUsageList({ purpose: 'edit', productCode: 'OWNED' })
  expect(state.get).toHaveBeenCalledWith('/demo/export-usage/edit-candidates', { params: { page: 0, size: 10, productCode: 'OWNED' } })
  expect(state.get).toHaveBeenCalledTimes(1)
 })
 it('filters before pagination preserve string IDs and reject old scope selectors', async () => { state.get.mockResolvedValue({ total: 1, rows: [{ id: '9007199254740993', revision: '9007199254740994', fieldAccess: { readable: ['productCode'], writable: [] }, definition: { productCode: 'OWNED' } }] }); const result = await demoExportUsageList({ current: 2, pageSize: 10, productCode: 'OWNED' }); expect(state.get).toHaveBeenCalledWith('/demo/export-usage', { params: { page: 1, size: 10, productCode: 'OWNED' } }); expect(result.records[0].id).toBe('9007199254740993'); await expect(demoExportUsageList({ activeTenantId: 12 } as any)).rejects.toThrow('旧作用域') })
 it('marks a list refresh after a confirmed create without sending the flag to the server', async () => {
  state.get.mockResolvedValue({ total: 0, rows: [] })
  await demoExportUsageList({ purpose: 'edit' }, true)
  expect(state.get).toHaveBeenCalledWith('/demo/export-usage/edit-candidates', {
   params: { page: 0, size: 10 }, nativeDemoListAfterCreate: true,
  })
 })
 it('late reads cannot enter a new runtime scope', async () => { let resolve!: (value: any) => void; state.get.mockReturnValue(new Promise(value => { resolve = value })); const pending = getDemoExportUsage('1'); state.user.value = { ...state.user.value, activeScopeType: 'PLATFORM', activeScopeId: null, activeTenantId: null, permissionsVersion: 'pv-2' }; resolve({ id: '1', revision: '1', definition: { productCode: 'OLD' } }); await expect(pending).rejects.toThrow('身份、作用域或授权版本') })
 it('clear prepares exact targets then commits only the immutable opaque preview', async () => { const preview = nativeDemoContext(), target = { id: '1', revision: '2', preview } as DemoExportUsage; state.post.mockResolvedValueOnce(prepared('bulk-delete')).mockResolvedValueOnce({ mutation: { commandId: command, resultRevision: '1', affectedIds: ['1'] }, generation: null }); await bulkDeleteDemoExportUsage([target], command); expect(state.post).toHaveBeenNthCalledWith(1, '/demo/export-usage/prepare/bulk-delete', { commandId: command, input: { targets: [{ id: '1', revision: '2' }] }, expectedActorId: '7', expectedScopeType: 'TENANT', expectedScopeId: '11' }); expect(state.post).toHaveBeenNthCalledWith(2, '/demo/export-usage/commit/bulk-delete', { commandId: command, previewId }); await expect(bulkDeleteDemoExportUsage([], command)).rejects.toThrow(); await expect(bulkDeleteDemoExportUsage([target, target], command)).rejects.toThrow() })
 it('scope changes while preparing prohibit the commit even when revisions are identical', async () => { const preview = nativeDemoContext(), target = { id: '1', revision: '2', preview } as DemoExportUsage; let resolve!: (value: any) => void; state.post.mockReturnValueOnce(new Promise(done => { resolve = done })); const pending = bulkDeleteDemoExportUsage([target], command); state.user.value = { ...state.user.value, activeScopeId: '12', activeTenantId: '12' }; resolve(prepared('bulk-delete')); await expect(pending).rejects.toThrow('身份、作用域或授权版本'); expect(state.post).toHaveBeenCalledTimes(1) })
 it('malformed server source receipt cannot be silently replaced with current authority', async () => { const preview = nativeDemoContext(), target = { id: '1', revision: '2', preview } as DemoExportUsage; state.post.mockResolvedValueOnce({ ...prepared('bulk-delete'), sourceHash: null }); await expect(bulkDeleteDemoExportUsage([target], command)).rejects.toThrow('服务端固定'); expect(state.post).toHaveBeenCalledTimes(1) })
 it('stale previews and numeric revisions produce no request', async () => { const preview = nativeDemoContext(); state.user.value = { ...state.user.value, permissionsVersion: 'pv-2' }; await expect(updateDemoExportUsage('1', { commandId: command, expectedRevision: '1', definition: {} as DemoUsageDefinition }, preview)).rejects.toThrow('身份、作用域或授权版本'); await expect(updateDemoExportUsage('1', { commandId: command, expectedRevision: 1 as any, definition: {} as DemoUsageDefinition }, preview)).rejects.toThrow('字符串'); expect(state.post).not.toHaveBeenCalled() })
 it('accepts the canonical string count produced by the real Long serializer without losing precision', async () => {
  state.get.mockResolvedValue({ total: '1', rows: [{ id: '2', revision: '1', fieldAccess: { readable: ['productCode'], writable: [] }, definition: { productCode: 'OWNED' } }] })
  expect((await demoExportUsageList({})).total).toBe(1)
  for (const total of ['01', '-1', '1e2', '9007199254740992', 9007199254740992, null]) {
   state.get.mockResolvedValue({ total, rows: [] }); await expect(demoExportUsageList({})).rejects.toThrow('受控分页结果无效')
  }
 })
})

describe('native demo draft command outcome', () => {
 const definition = { productCode:'OWNED', description:'Original' } as DemoUsageDefinition
 const committed = (commandId = command, id = '41') => ({ mutation:{ commandId, resultRevision:'1', affectedIds:[id] }, generation:null })
 const denied = () => ({ confirmedRejectedUrl:'/demo/export-usage/commit/create', response:{status:403}, message:'Field denied' })
 beforeEach(() => { vi.resetAllMocks(); sessionStorage.clear(); state.user.value = { id:'7', activeScopeType:'TENANT', activeScopeId:'11', activeTenantId:'11', permissionsVersion:'pv-1' } })
 it('uses a new command only for a changed draft after a definitive first commit rejection', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockResolvedValueOnce(prepared('create')).mockRejectedValueOnce(denied())
  await expect(createDemoExportUsage({commandId:command,definition},preview,session)).rejects.toMatchObject({response:{status:403}})
  expect(session.attempt?.phase).toBe('rejected')
  state.post.mockImplementation(async (url,body) => url.includes('/prepare/') ? {...prepared('create'),commandId:body.commandId} : committed(body.commandId))
  await createDemoExportUsage({commandId:command,definition:{...definition,description:'Changed'}},preview,session)
  const secondPrepare = state.post.mock.calls[2]!
  expect(secondPrepare[1].commandId).not.toBe(command)
  expect(secondPrepare[1].input.definition.description).toBe('Changed')
  expect(secondPrepare[2]).toEqual({nativeDemoDraftErrorsLocally:true})
 })
 it.each([403,428])('manually prepares unchanged content afresh after a definitive %s, including expired confirmation', async status => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockResolvedValueOnce(prepared('create')).mockRejectedValueOnce({...denied(),response:{status}})
  await expect(createDemoExportUsage({commandId:command,definition},preview,session)).rejects.toBeDefined()
  expect(state.post).toHaveBeenCalledTimes(2)
  state.post.mockImplementation(async (url,body) => url.includes('/prepare/') ? {...prepared('create'),commandId:body.commandId} : committed(body.commandId))
  await createDemoExportUsage({commandId:command,definition},preview,session)
  expect(state.post.mock.calls.map(call=>call[0])).toEqual(['/demo/export-usage/prepare/create','/demo/export-usage/commit/create','/demo/export-usage/prepare/create','/demo/export-usage/commit/create'])
  expect(state.post.mock.calls[2]![1].commandId).not.toBe(command)
  expect(state.post.mock.calls[2]![1].input.definition).toEqual(definition)
 })
 it('sticks to the original command after a timeout even when retry is forbidden or the preview expired', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockResolvedValueOnce(prepared('create')).mockRejectedValueOnce(new Error('timeout'))
  await expect(createDemoExportUsage({commandId:command,definition},preview,session)).rejects.toThrow('timeout')
  await expect(createDemoExportUsage({commandId:command,definition:{...definition,description:'Changed'}},preview,session)).rejects.toThrow('原保存结果尚未确认')
  expect(state.post).toHaveBeenCalledTimes(2)
  state.get.mockRejectedValueOnce(denied())
  await expect(checkNativeDemoWriteResult(session)).rejects.toBeDefined()
  expect(session.attempt?.phase).toBe('unknown')
  expect(session.attempt?.commandId).toBe(command)
  expect(session.attempt?.input.definition).toEqual(definition)
  state.get.mockResolvedValueOnce({commandId:command,verb:'create',status:'APPLIED',mutation:committed().mutation})
  await expect(checkNativeDemoWriteResult(session)).resolves.toMatchObject({status:'APPLIED',mutation:{affectedIds:['41']}})
  expect(state.post).toHaveBeenCalledTimes(2)
  expect(state.get).toHaveBeenLastCalledWith(`/demo/export-usage/commands/create/${command}/result`, {nativeDemoResultErrorsLocally:true})
 })
 it.each([{mutation:null},committed('32345678-1234-1234-1234-123456789abc'),{...committed(),mutation:{...committed().mutation,affectedIds:[41]}}])('keeps a malformed successful response uncertain', async result => {
  const session: NativeDemoWriteSession = {}
  state.post.mockResolvedValueOnce(prepared('create')).mockResolvedValueOnce(result)
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),session)).rejects.toThrow('回执')
  expect(session.attempt?.phase).toBe('unknown')
 })
 it('does not treat post-response context drift as a definitive rejection', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockResolvedValueOnce(prepared('create')).mockImplementationOnce(async()=>{state.user.value={...state.user.value,permissionsVersion:'pv-2'};return committed()})
  await expect(createDemoExportUsage({commandId:command,definition},preview,session)).rejects.toThrow('授权版本')
  expect(session.attempt?.phase).toBe('unknown')
  state.get.mockRejectedValueOnce(new Error('current permission denied'))
  await expect(checkNativeDemoWriteResult(session)).rejects.toThrow('current permission denied')
  expect(state.post).toHaveBeenCalledTimes(2)
 })
 it('treats an unmarked HTTP status as uncertain and never invents rollback proof', async () => {
  const session: NativeDemoWriteSession = {}
  state.post.mockResolvedValueOnce(prepared('create')).mockRejectedValueOnce({response:{status:403}})
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),session)).rejects.toBeDefined()
  expect(session.attempt?.phase).toBe('unknown')
 })
 it('permits a new intent after preparation failure because no commit was sent', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockRejectedValueOnce(new Error('prepare response lost'))
  await expect(createDemoExportUsage({commandId:command,definition},preview,session)).rejects.toThrow('prepare response lost')
  state.post.mockImplementation(async(url,body)=>url.includes('/prepare/')?{...prepared('create'),commandId:body.commandId}:committed(body.commandId))
  await createDemoExportUsage({commandId:command,definition:{...definition,description:'Changed'}},preview,session)
  expect(state.post.mock.calls[1]![0]).toBe('/demo/export-usage/prepare/create')
  expect(state.post.mock.calls[1]![1].commandId).not.toBe(command)
 })
 it('serializes saves and captures the input before an in-flight user edit', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext(), edited={...definition}
  let finish!: (value: unknown)=>void
  state.post.mockResolvedValueOnce(prepared('create')).mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}))
  const first=createDemoExportUsage({commandId:command,definition:edited},preview,session)
  await Promise.resolve();await Promise.resolve()
  edited.description='Changed while waiting'
  await expect(createDemoExportUsage({commandId:command,definition:edited},preview,session)).rejects.toThrow('正在处理')
  expect(session.attempt?.input.definition).toEqual(definition)
  expect(state.post).toHaveBeenCalledTimes(2)
  finish(committed());await first
 })
 it('confirms an uncertain update through a read without re-preparing its stale revision', async () => {
  const session: NativeDemoWriteSession = {}, preview = nativeDemoContext()
  state.post.mockResolvedValueOnce(prepared('update')).mockRejectedValueOnce(new Error('timeout'))
  state.get.mockResolvedValueOnce({commandId:command,verb:'update',status:'APPLIED',mutation:{commandId:command,resultRevision:'2',affectedIds:['41']}})
  await expect(updateDemoExportUsage('41',{commandId:command,expectedRevision:'1',definition:{description:'Updated'}},preview,session)).rejects.toThrow('timeout')
  await checkNativeDemoWriteResult(session)
  expect(state.post.mock.calls.map(call=>call[0])).toEqual(['/demo/export-usage/prepare/update','/demo/export-usage/commit/update'])
 })
})

it('loads the edit form through the edit capability endpoint', async () => {
 state.get.mockResolvedValue({ id: '1', revision: '2', fieldAccess: { readable: ['productCode'], writable: [] }, definition: { productCode: 'OWNED' } })
 await getDemoExportUsageForEdit('1')
 expect(state.get).toHaveBeenCalledWith('/demo/export-usage/1/edit')
})

describe('native demo pending result recovery', () => {
 const definition = {productCode:'OWNED',apiKey:'never-store-this'} as DemoUsageDefinition
 const key = 'native-demo-pending:v1:7:TENANT:11:create'
 beforeEach(()=>{vi.restoreAllMocks();vi.resetAllMocks();sessionStorage.clear();state.user.value={id:'7',activeScopeType:'TENANT',activeScopeId:'11',permissionsVersion:'p1'}})
 async function lost(session: NativeDemoWriteSession = {}) {
  state.post.mockResolvedValueOnce(prepared('create')).mockRejectedValueOnce(new Error('timeout'))
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),session)).rejects.toThrow('timeout')
  return session
 }
 it('persists only the command before commit and restores across authorization versions without replay',async()=>{
  state.post.mockResolvedValueOnce(prepared('create')).mockImplementationOnce(async()=>{expect(sessionStorage.getItem(key)).toBe(command);throw new Error('timeout')})
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),{})).rejects.toThrow('timeout')
  expect(sessionStorage.length).toBe(1);expect(sessionStorage.getItem(key)).not.toContain('never-store-this')
  state.user.value.permissionsVersion='p2'
  const recovered: NativeDemoWriteSession={};expect(restoreNativeDemoPending(recovered)).toBe(true)
  expect(recovered.attempt).toBeUndefined()
  state.get.mockResolvedValueOnce({commandId:command,verb:'create',status:'APPLIED',mutation:{commandId:command,resultRevision:'2',affectedIds:['41']}})
  await expect(checkNativeDemoWriteResult(recovered)).rejects.toThrow('初始修订')
  expect(sessionStorage.getItem(key)).toBe(command)
  state.get.mockResolvedValueOnce({commandId:command,verb:'create',status:'APPLIED',mutation:{commandId:command,resultRevision:'1',affectedIds:['41']}})
  expect((await checkNativeDemoWriteResult(recovered)).status).toBe('APPLIED')
  expect(state.post).toHaveBeenCalledTimes(2);expect(sessionStorage.length).toBe(0)
 })
 it('does not send a commit when persistence fails',async()=>{
  state.post.mockResolvedValueOnce(prepared('create'))
  vi.spyOn(Storage.prototype,'setItem').mockImplementation(()=>{throw new Error('storage disabled')})
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),{})).rejects.toThrow('storage disabled')
  expect(state.post.mock.calls.map(call=>call[0])).toEqual(['/demo/export-usage/prepare/create'])
 })
 it('blocks new commands when storage reads fail or a marker is malformed',async()=>{
  sessionStorage.setItem(key,'broken')
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),{})).rejects.toThrow('UUID')
  vi.spyOn(Storage.prototype,'getItem').mockImplementation(()=>{throw new Error('unavailable')})
  await expect(createDemoExportUsage({commandId:command,definition},nativeDemoContext(),{})).rejects.toThrow('unavailable')
  expect(state.post).not.toHaveBeenCalled()
 })
 it('keeps unknown, denied, and malformed result markers and never issues another write',async()=>{
  const session=await lost()
  for (const result of [{commandId:command,verb:'create',status:'UNKNOWN',mutation:null},{commandId:command,verb:'update',status:'NOT_APPLIED_FINAL',mutation:null},{commandId:command,verb:'create',status:'APPLIED',mutation:null}]) {
   state.get.mockResolvedValueOnce(result);try{await checkNativeDemoWriteResult(session)}catch{}
   expect(sessionStorage.getItem(key)).toBe(command);expect(session.attempt?.phase).toBe('unknown')
  }
  state.get.mockRejectedValueOnce({response:{status:403}});await expect(checkNativeDemoWriteResult(session)).rejects.toBeDefined()
  expect(sessionStorage.getItem(key)).toBe(command);expect(state.post).toHaveBeenCalledTimes(2)
 })
 it('only a terminal not-applied result releases the edited draft for another manual save',async()=>{
  const session=await lost();state.get.mockResolvedValueOnce({commandId:command,verb:'create',status:'NOT_APPLIED_FINAL',mutation:null})
  await checkNativeDemoWriteResult(session);expect(session.attempt?.phase).toBe('rejected');expect(sessionStorage.getItem(key)).toBeNull()
  expect(state.post).toHaveBeenCalledTimes(2)
  state.post.mockImplementation(async(url,body)=>url.includes('/prepare/')?{...prepared('create'),commandId:body.commandId}:{mutation:{commandId:body.commandId,resultRevision:'1',affectedIds:['42']},generation:null})
  await createDemoExportUsage({commandId:command,definition},nativeDemoContext(),session)
  expect(state.post.mock.calls[2]![1].commandId).not.toBe(command)
 })
 it('does not clear either owner marker when a result arrives after an identity change',async()=>{
  const session=await lost(),otherKey='native-demo-pending:v1:8:TENANT:11:create',other='32345678-1234-1234-1234-123456789abc'
  sessionStorage.setItem(otherKey,other)
  state.get.mockImplementationOnce(async()=>{state.user.value={...state.user.value,id:'8',permissionsVersion:'p2'};return {commandId:command,verb:'create',status:'APPLIED',mutation:{commandId:command,resultRevision:'1',affectedIds:['41']}}})
  await expect(checkNativeDemoWriteResult(session)).rejects.toThrow('身份、作用域或授权版本')
  expect(sessionStorage.getItem(key)).toBe(command);expect(sessionStorage.getItem(otherKey)).toBe(other)
  expect(state.post).toHaveBeenCalledTimes(2)
 })
 it('does not restore another actor or tenant marker and retains it for the original owner',async()=>{
  await lost();state.user.value={...state.user.value,id:'8'}
  expect(restoreNativeDemoPending({})).toBe(false)
  state.user.value={...state.user.value,id:'7',activeScopeId:'12'}
  expect(restoreNativeDemoPending({})).toBe(false);expect(sessionStorage.getItem(key)).toBe(command)
 })
})


describe('explicit original generation recovery',()=>{
 beforeEach(()=>{vi.resetAllMocks();state.user.value={id:'7',activeScopeType:'TENANT',activeScopeId:'11',permissionsVersion:'pv-1'}})
 const receipt=()=>({jobId:previewId,revision:'4',status:'PENDING' as const,expectedRows:2,stagedRows:0,authorityUntil:new Date(Date.now()+60000).toISOString(),dispatchState:'BLOCKED' as const,dispatchRevision:'2',retryEligible:true,preview:nativeDemoContext()})
 it('sends only exact revisions and requires matching recovery receipt',async()=>{
  state.post.mockResolvedValue({commandId:command,jobId:previewId,generationRevision:'4',dispatchRevision:'3',dispatchState:'READY'})
  await retryDemoUsageGeneration(receipt(),command)
  expect(state.post).toHaveBeenCalledWith(`/demo/export-usage/generate/${previewId}/retry`,{commandId:command,expectedGenerationRevision:'4',expectedDispatchRevision:'2'},{nativeDemoDraftErrorsLocally:true})
 })
 it('never automatically retries a denial or transport failure',async()=>{
  state.post.mockRejectedValue({response:{status:403}})
  await expect(retryDemoUsageGeneration(receipt(),command)).rejects.toBeDefined();expect(state.post).toHaveBeenCalledOnce()
 })
 it('rejects ineligible targets before any request',async()=>{
  await expect(retryDemoUsageGeneration({...receipt(),retryEligible:false},command)).rejects.toThrow('重新读取');expect(state.post).not.toHaveBeenCalled()
 })
 it('retains structured verification refusal and resubmits only on a second explicit call',async()=>{
  const draft:GenerationRetryDraft={commandId:command,receipt:receipt(),phase:'ready'}
  state.post.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:demo:generation:retry'}}})
  await expect(submitGenerationRetry(draft)).rejects.toBeDefined()
  expect(draft.phase).toBe('verification');expect(state.post).toHaveBeenCalledOnce()
  state.post.mockResolvedValueOnce({commandId:command,jobId:previewId,generationRevision:'4',dispatchRevision:'3',dispatchState:'READY'})
  await submitGenerationRetry(draft)
  expect(state.post.mock.calls[0]![1]).toEqual(state.post.mock.calls[1]![1]);expect(draft.phase).toBe('succeeded')
 })
 it.each([new Error('timeout'),{response:{status:500}},{response:{status:428,data:{code:'OTHER'}}}])('locks unknown outcomes without replay',async error=>{
  const draft:GenerationRetryDraft={commandId:command,receipt:receipt(),phase:'ready'}
  state.post.mockRejectedValueOnce(error);await expect(submitGenerationRetry(draft)).rejects.toBeDefined()
  expect(draft.phase).toBe('unknown');await expect(submitGenerationRetry(draft)).rejects.toBeDefined();expect(state.post).toHaveBeenCalledOnce()
 })
 it('distinguishes a confirmed forbidden result from unknown submission',async()=>{
  const draft:GenerationRetryDraft={commandId:command,receipt:receipt(),phase:'ready'}
  state.post.mockRejectedValueOnce({confirmedRejectedUrl:`/demo/export-usage/generate/${previewId}/retry`,response:{status:403}})
  await expect(submitGenerationRetry(draft)).rejects.toBeDefined();expect(draft.phase).toBe('rejected')
 })

})
