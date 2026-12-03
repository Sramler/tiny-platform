import { expect, it, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: mocks }))
import { listCarrierPage, listCarriers, getCarrier, getCarrierForEdit, createCarrier, getCarrierRequirements } from './carrier'
import { menuTreeAll, getMenuRequirements, getMenuForEdit } from './menu'
it.each(['UI_ACTION','API_ENDPOINT'] as const)('keeps %s editing reads separate from independent viewing',async kind=>{
  mocks.get.mockResolvedValue({id:'42',kind,tenantId:null,parentMenuId:'4'})
  expect(await getCarrierForEdit(kind,42)).toMatchObject({id:42,parentMenuId:4})
  expect(mocks.get).toHaveBeenLastCalledWith(`/sys/${kind==='UI_ACTION'?'ui-actions':'api-endpoints'}/42/edit`)
  await getCarrier(kind,42)
  expect(mocks.get).toHaveBeenLastCalledWith(`/sys/${kind==='UI_ACTION'?'ui-actions':'api-endpoints'}/42`)
})
it('loads menu edit content through object-authorized editing endpoint',async()=>{
  mocks.get.mockResolvedValue({id:'42',parentId:'4'})
  expect(await getMenuForEdit(42)).toMatchObject({id:42,parentId:4})
  expect(mocks.get).toHaveBeenLastCalledWith('/sys/menus/42/edit')
})
it('normalizes serialized Long IDs before parent matching and selector use', async () => {
  mocks.get.mockResolvedValueOnce([{ id: '8', tenantId: '21', parentMenuId: '4', parentUiActionId: null, kind: 'UI_ACTION', presentationKind: 'TAB' }])
  const [tab] = await listCarriers('UI_ACTION', { parentMenuId: 4 })
  expect(tab).toMatchObject({ id: 8, tenantId: 21, parentMenuId: 4, parentUiActionId: null })
  mocks.get.mockResolvedValueOnce({ id: '9', tenantId: null, parentMenuId: '4', parentUiActionId: '8' })
  expect(await getCarrier('UI_ACTION', 9)).toMatchObject({ id: 9, parentMenuId: 4, parentUiActionId: 8 })
  mocks.get.mockResolvedValueOnce([{ id: '4', parentId: null, children: [{ id: '5', parentId: '4' }] }])
  expect(await menuTreeAll()).toMatchObject([{ id: 4, children: [{ id: 5, parentId: 4 }] }])
})
it('normalizes the visible reference target and preserves a concealed target on edit read', async () => {
  const source = { id: '7', tenantId: null, functionReference: true, functionReferenceFixed: true }
  mocks.get.mockResolvedValueOnce({ content: [{ ...source, referenceTarget: { id: '9', name: 'submit', pageTitle: '审批' } }], totalElements: 1 })
  const page = await listCarrierPage('UI_ACTION', { limit: 20, offset: 0 })
  expect(page.content[0]?.referenceTarget).toEqual({ id: 9, name: 'submit', pageTitle: '审批' })
  mocks.get.mockResolvedValueOnce({ ...source, referenceTarget: null })
  expect(await getCarrierForEdit('UI_ACTION', 7)).toMatchObject({ functionReference: true, functionReferenceFixed: true, referenceTarget: null })
})
it('normalizes create receipts and rejects unsafe or malformed identifiers', async () => {
  mocks.post.mockResolvedValueOnce({ id: '12' })
  expect(await createCarrier('API_ENDPOINT', { name: 'a', title: 'A', uri: '/a', method: 'GET', enabled: true })).toEqual({ id: 12 })
  for (const id of ['9007199254740993', '1e3', '4.5', 9007199254740992]) {
    mocks.get.mockResolvedValueOnce([{ id, tenantId: null }])
    await expect(listCarriers('UI_ACTION', {})).rejects.toThrow()
  }
})

it('normalizes requirement Long IDs without changing groups or negation semantics', async () => {
  const wire = JSON.parse('{"values":[{"requiredPermissionId":"21741","group":2,"negated":true},{"requiredPermissionId":"20310","group":4,"negated":false}]}')
  const expected = {values:[{requiredPermissionId:21741,group:2,negated:true},{requiredPermissionId:20310,group:4,negated:false}]}
  mocks.get.mockResolvedValueOnce(wire)
  expect(await getCarrierRequirements('UI_ACTION', 5754)).toEqual(expected)
  mocks.get.mockResolvedValueOnce(wire)
  expect(await getMenuRequirements(295)).toEqual(expected)
  expect(wire.values[0].requiredPermissionId).toBe('21741')
})
it.each(['9007199254740993', '3.5', '0'])('rejects unsafe or malformed requirement IDs %s at both read boundaries', async id => {
  mocks.get.mockResolvedValueOnce({values:[{requiredPermissionId:id,group:2,negated:true}]})
  await expect(getCarrierRequirements('UI_ACTION',5754)).rejects.toThrow()
  mocks.get.mockResolvedValueOnce({values:[{requiredPermissionId:id,group:2,negated:true}]})
  await expect(getMenuRequirements(295)).rejects.toThrow()
})

it.each([['284',284],['0',0],[284,284],['9007199254740991',Number.MAX_SAFE_INTEGER]])('normalizes page count %s without precision loss',async(wire,expected)=>{
  mocks.get.mockResolvedValueOnce({content:[],totalElements:wire})
  expect((await listCarrierPage('API_ENDPOINT',{limit:20,offset:0})).totalElements).toBe(expected)
})
it('sends the exact UI action identifier with the server-side paging parameters', async () => {
  mocks.get.mockResolvedValueOnce({ content: [], totalElements: '0' })
  const query = { identifier: 'access:role:list', enabled: true, limit: 20, offset: 20 }
  await listCarrierPage('UI_ACTION', query)
  expect(mocks.get).toHaveBeenLastCalledWith('/sys/ui-actions', { params: { ...query, paged: true } })
})
it.each(['referenceSourceId', 'referenceTargetId'])('looks up %s using the paged UI action list', async parameter => {
  mocks.get.mockResolvedValueOnce({ content: [], totalElements: '0' })
  const query = { [parameter]: 51, limit: 10, offset: 10 }
  await listCarrierPage('UI_ACTION', query)
  expect(mocks.get).toHaveBeenLastCalledWith('/sys/ui-actions', { params: { ...query, paged: true } })
})
it.each(['9007199254740993',9007199254740992,'1e3','1.5',-1,'-1',null,undefined])('rejects unsafe page count %s rather than rounding',async(wire)=>{
  mocks.get.mockResolvedValueOnce({content:[],totalElements:wire})
  await expect(listCarrierPage('API_ENDPOINT',{limit:20,offset:0})).rejects.toThrow()
})
