import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'
import { ref } from 'vue'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import Antd from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ read: vi.fn(), write: vi.fn(), catalog: vi.fn(), condition: vi.fn(), permissions: vi.fn() }))
vi.mock('../../api/role', () => ({ getRoleNavigationGrants: mocks.read, writeRoleNavigationGrants: mocks.write, getGrantCondition: mocks.condition, getRolePermissions: mocks.permissions }))
vi.mock('../../api/permission', () => ({ getPermissionList: mocks.catalog }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: ref({ id: 1, permissionsVersion: '1' }) }) }))
import ResourceTransfer from './ResourceTransfer.vue'
const nodes = [{ key:'MENU:1', title:'测试页面',kind:'MENU',requirements:[] },{ key:'UI_ACTION:2',parentKey:'MENU:1',title:'编辑测试记录',kind:'UI_ACTION',ownPermissionIds:['9','10'],independentPermissionIds:[],requirements:[{group:0,permissionId:'9',negated:false},{group:0,permissionId:'10',negated:false}] }]
const snapshot = {revision:'1',catalogRevision:'1',businessRevision:'b'.repeat(64),businessPermissionIds:[],selectedKeys:[],nodes}
let wrapper: VueWrapper
async function clickText(text: string) {
  const button = [...document.querySelectorAll('button')].find(element => element.textContent?.replace(/\s/g,'').includes(text.replace(/\s/g,'')))
  expect(button, `button ${text}`).toBeTruthy(); button!.click(); await flushPromises()
}
async function choose(label: string, option: string) {
  const input = document.querySelector(`[aria-label="${label}"]`)!
  expect(input).toBeTruthy()
  const trigger = input.closest('.ant-select')!.querySelector('.ant-select-selector')!
  trigger.dispatchEvent(new MouseEvent('mousedown',{bubbles:true})); await flushPromises()
  const item=[...document.querySelectorAll('.ant-select-item-option')].find(element => element.textContent?.includes(option))!
  expect(item, option).toBeTruthy(); item.dispatchEvent(new MouseEvent('click',{bubbles:true})); await flushPromises()
}
async function begin() {
  wrapper=mount(ResourceTransfer,{attachTo:document.body,props:{open:true,roleId:7},global:{plugins:[Antd]}}); await flushPromises()
  const row=[...document.querySelectorAll('tr')].filter(element => element.textContent?.includes('编辑测试记录')).find(element => !(element.querySelector('input[type="checkbox"]') as HTMLInputElement)?.disabled)!
  expect(row).toBeTruthy(); (row.querySelector('input[type="checkbox"]') as HTMLInputElement).click(); await flushPromises()
  expect(document.querySelector('.ant-drawer-title')?.textContent).not.toBe('功能授权')
  expect(mocks.condition).toHaveBeenCalled()
}
beforeEach(() => {
  vi.clearAllMocks();vi.stubGlobal('ResizeObserver',class {observe(){} disconnect(){}})
  mocks.read.mockResolvedValue(snapshot);mocks.permissions.mockResolvedValue([])
  mocks.catalog.mockResolvedValue([{id:'9',permissionName:'读取测试记录'},{id:'10',permissionName:'保存测试记录'}])
  mocks.condition.mockImplementation(async (_role,id) => ({revision:id,resourceType:'test',attributes:[],conditionDocument:null,readableFields: id==='9'?['name']:[],writableFields:id==='10'?['name']:[]}))
  mocks.write.mockResolvedValue({...snapshot,selectedKeys:nodes.map(node=>node.key),businessPermissionIds:['9','10']})
})
afterEach(()=>{wrapper?.unmount();document.body.innerHTML=''})
describe('role authorization reachable DOM workflow',()=>{
  it('shows shared fields once, preserves mixed grants until explicitly changed, and never invents writable support', async () => {
    mocks.condition.mockImplementation(async (_role,id) => ({revision:id,resourceType:'test',attributes:[],conditionDocument:JSON.stringify({kind:'constant',value:false}),readableFields:['name'],writableFields:id==='10'?['name']:[],fieldRulesDocument:JSON.stringify({readable:id==='9'?['name']:[],writable:[]})}))
    await begin()
    const read = document.querySelector('input[aria-label="name：读取"]') as HTMLInputElement
    const write = document.querySelector('input[aria-label="name：修改"]') as HTMLInputElement
    expect(document.querySelectorAll('input[aria-label="name：读取"]')).toHaveLength(1)
    expect(read.closest('.ant-checkbox')?.classList.contains('ant-checkbox-indeterminate')).toBe(true)
    expect(mocks.write).not.toHaveBeenCalled()
    read.click(); await flushPromises()
    expect(write.checked).toBe(false)
    await clickText('保存本次授权')
    const changes=mocks.write.mock.calls[0]![1].businessConditions
    expect(changes).toEqual(expect.arrayContaining([
      expect.objectContaining({permissionId:'9',fieldRulesDocument:'{"readable":["name"],"writable":[]}'}),
      expect.objectContaining({permissionId:'10',fieldRulesDocument:'{"readable":["name"],"writable":[]}'}),
    ]))
  })
  it('keeps read-only role selections disabled', async () => {
    wrapper=mount(ResourceTransfer,{attachTo:document.body,props:{open:true,roleId:7,writable:false},global:{plugins:[Antd]}});await flushPromises()
    const boxes=[...document.querySelectorAll('tr input[type="checkbox"]')] as HTMLInputElement[]
    expect(boxes.length).toBeGreaterThan(0);expect(boxes.every(input=>input.disabled)).toBe(true)
    expect(mocks.write).not.toHaveBeenCalled()
  })
  it('saves a single-action function without an invalid shared proof and keeps validation-error drafts', async()=>{
    mocks.read.mockResolvedValue({...snapshot,nodes:[nodes[0],{...nodes[1],ownPermissionIds:['9'],requirements:[{group:0,permissionId:'9',negated:false}]}]})
    mocks.condition.mockResolvedValue({revision:'9',resourceType:'test',attributes:[],conditionDocument:null})
    await begin();await choose('条件类型','固定范围');await choose('固定范围','全部符合策略')
    mocks.write.mockRejectedValueOnce({response:{status:400},message:'配置校验失败'})
    await clickText('保存本次授权')
    expect(mocks.write.mock.calls[0]![1].sharedScopes).toEqual([])
    expect(mocks.write.mock.calls[0]![1].businessConditions).toEqual([expect.objectContaining({permissionId:'9'})])
    expect(document.body.textContent).toContain('配置校验失败')
    await clickText('保存本次授权')
    expect(mocks.write.mock.calls[1]![1]).toEqual(mocks.write.mock.calls[0]![1])
  })
  it('requires separate explicit object ranges and commits the complete function atomically',async()=>{
    mocks.condition.mockImplementation(async (_role,id)=>({revision:id,resourceType:id,attributes:[],conditionDocument:null}))
    await begin();expect(document.body.textContent).toContain('范围不会相互复制')
    expect(document.querySelectorAll('[aria-label="条件类型"]')).toHaveLength(2)
    await clickText('保存本次授权');expect(mocks.write).not.toHaveBeenCalled()
    async function conditionFor(id: string) {
      const scope=document.querySelector(`[data-scope-permission="${id}"]`)!
      const input=scope.querySelector('[aria-label="条件类型"]')!
      input.closest('.ant-select')!.querySelector('.ant-select-selector')!.dispatchEvent(new MouseEvent('mousedown',{bubbles:true}));await flushPromises()
      // Ant Design Vue reuses its TEST_OR_SSR list ID in tests. Select the
      // actually open popup, not a hidden popup belonging to another editor.
      const popup=await vi.waitFor(()=>{
        const open=[...document.querySelectorAll<HTMLElement>('.ant-select-dropdown')]
          .filter(element=>!element.classList.contains('ant-select-dropdown-hidden') && element.style.display!=='none')
        expect(open).toHaveLength(1)
        return open[0]!
      })
      const item=[...popup.querySelectorAll('.ant-select-item-option')].find(element=>element.textContent?.includes('固定范围'))!
      item.dispatchEvent(new MouseEvent('click',{bubbles:true}));await flushPromises()
    }
    await conditionFor('9')
    await clickText('保存本次授权');expect(mocks.write).not.toHaveBeenCalled()
    await conditionFor('10')
    mocks.write.mockRejectedValueOnce({response:{status:403},message:'授予范围拒绝'})
    await clickText('保存本次授权')
    expect(mocks.write, document.body.textContent || '').toHaveBeenCalledTimes(1)
    const command=mocks.write.mock.calls[0]![1]
    expect(command.sharedScopes).toEqual([])
    expect(command.businessConditions).toEqual(expect.arrayContaining(['9','10'].map(permissionId=>expect.objectContaining({permissionId,conditionDocument:'{"kind":"constant","value":false}'}))))
    expect(document.body.textContent).toContain('本次功能选择和范围已保留')
    expect(document.querySelectorAll('[data-scope-permission]')).toHaveLength(2)
    expect(mocks.write).toHaveBeenCalledTimes(1)
  })
  it('requires an explicit visible confirmation before merging different old ranges',async()=>{
    mocks.condition.mockImplementation(async (_role,id)=>({revision:id,resourceType:'test',attributes:[],conditionDocument:JSON.stringify({kind:'constant',value:id==='9'})}))
    await begin();await choose('条件类型','固定范围');await choose('固定范围','全部符合策略')
    expect(document.body.textContent).toContain('现有范围不同')
    await clickText('保存本次授权');expect(mocks.write).not.toHaveBeenCalled()
    const confirmation=[...document.querySelectorAll('label.ant-checkbox-wrapper')].find(element=>element.textContent?.includes('确认将以上现有范围统一'))!
    expect(confirmation).toBeTruthy();(confirmation.querySelector('input') as HTMLInputElement).click();await flushPromises()
    await clickText('保存本次授权');expect(mocks.write.mock.calls[0]![1].sharedScopes[0].replaceDifferentConditions).toBe(true)
  })
  it('keeps visible field selections after a business version conflict and blocks resubmission',async()=>{
    await begin();await choose('条件类型','固定范围');await choose('固定范围','全部符合策略')
    const fields=()=>[...document.querySelectorAll<HTMLInputElement>('.field-capabilities input[type="checkbox"]')]
    fields()[0]!.click();await flushPromises()
    fields()[1]!.click();await flushPromises()
    mocks.write.mockRejectedValueOnce({response:{status:409,data:{errorCode:'ROLE_AUTHORIZATION_VERSION_CONFLICT'}}})
    await clickText('保存本次授权');await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1)
    expect(document.body.textContent).toContain('授权版本已变化')
    expect(fields().map(field=>field.checked)).toEqual([true,true])
    const save=[...document.querySelectorAll('button')].find(button=>button.textContent?.trim()==='保存本次授权')
    expect(save?.disabled).toBe(true)
  })
  it('selects a function, edits one range and per-action fields, retains conflict/challenge drafts and saves only on manual confirmation',async()=>{
    await begin();await choose('条件类型','固定范围');await choose('固定范围','全部符合策略')
    const fields=[...document.querySelectorAll('.field-capabilities input[type="checkbox"]')]
    // Each action has its own explicit capability choice; selecting the read field does not select the write field.
    expect(fields).toHaveLength(2)
    ;(fields[0] as HTMLInputElement).click();await flushPromises()
    expect((fields[1] as HTMLInputElement).checked).toBe(false)
    ;(fields[1] as HTMLInputElement).click();await flushPromises()
    mocks.write.mockRejectedValueOnce({response:{status:409},message:'配置版本冲突'})
    await clickText('保存本次授权');expect(mocks.write).toHaveBeenCalledTimes(1)
    const command=mocks.write.mock.calls[0]![1]
    expect(command.businessConditions).toEqual(expect.arrayContaining([expect.objectContaining({permissionId:'9',fieldRulesDocument:'{"readable":["name"],"writable":[]}'}),expect.objectContaining({permissionId:'10',fieldRulesDocument:'{"readable":[],"writable":["name"]}'})]))
    expect(command.sharedScopes[0].permissionIds).toEqual(['10','9'])
    expect(document.body.textContent).toContain('配置版本冲突')
    mocks.write.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'access:role:permissions:change'}}})
    await clickText('保存本次授权');expect(mocks.write).toHaveBeenCalledTimes(2)
    expect(document.body.textContent).toContain('再次手动保存')
    window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed'));await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(2)
    await clickText('保存本次授权');expect(mocks.write).toHaveBeenCalledTimes(3)
    expect(mocks.write.mock.calls[2]![1]).toEqual(command)
  })
})
