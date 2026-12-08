import { resourcePresentationKey } from '../../composables/resourcePresentation'
import type { HttpResourceAttributes, OperationResourceAttributes } from '../../api/carrier'
import { mount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ getApiDependencies:vi.fn(),saveApiDependencies:vi.fn(),listCarriers:vi.fn() }))
const context=ref('v1'), allowed=ref(true), identityScopeKey=ref('actor-platform'), writeAllowed=ref(true)
const auth=()=>({context,identityScopeKey,allows:(...args:string[])=>allowed.value&&(!['update','edit'].includes(args.at(-1)!)||writeAllowed.value),capture:(...args:string[])=>{const old=context.value;return ()=>allowed.value&&(!['update','edit'].includes(args.at(-1)!)||writeAllowed.value)&&old===context.value}})
vi.mock('../../api/apiDependencies',()=>api)
vi.mock('../../api/carrier',()=>api)
vi.mock('../../composables/useCarrierAuthorization',()=>({useCarrierAuthorization:()=>auth()}))
vi.mock('../../composables/useMenuAuthorization',()=>({useMenuAuthorization:()=>{
  const authorization = auth()
  return {
    ...authorization,
    allows: (verb: string) => ['view', 'edit'].includes(verb) && authorization.allows(verb),
    capture: (verb: string) => ['view', 'edit'].includes(verb) ? authorization.capture(verb) : () => false,
  }
}}))
vi.mock('ant-design-vue',()=>({message:{success:vi.fn()}}))
import Editor from './ApiDependencyEditor.vue'
const slot={template:'<div><slot /></div>'}
const stubs={'a-space':slot,'a-spin':slot,'a-tag':slot,'a-divider':slot,'a-alert':{props:['message'],template:'<div>{{message}}</div>'},'a-table':true,'a-input':true,'a-select':true,'a-checkbox':{props:['checked'],emits:['update:checked'],template:'<input type="checkbox" :checked="checked" @change="$emit(\'update:checked\', $event.target.checked)" />'},'a-button':{props:['disabled'],emits:['click'],template:'<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>'}}

const writeLink=(id:number)=>({apiEndpointId:id,purpose:'AUXILIARY_READ',authorizationRelation:'INDEPENDENT_ACTION',businessAction:'fixture:read'})
const legacyLink=(id:number)=>({apiEndpointId:id,purpose:'LEGACY',authorizationRelation:'INDEPENDENT_ACTION',businessAction:null})
const dependencyView=(value:any)=>({...value,scope:value.scope??'PLATFORM',optionalGestureEndpointIds:value.optionalGestureEndpointIds??[],links:value.links??(value.endpoints??[]).map((row:any)=>({...legacyLink(row.id),dependencyUsage:(value.optionalGestureEndpointIds??[]).includes(row.id)?'OPTIONAL_GESTURE':'REQUIRED',managed:(value.optionalGestureEndpointIds??[]).includes(row.id),validationStatus:'UNRESOLVED',issue:'历史关系待分类',actualAction:null,executionPoint:null}))})
const mountEditor=()=>mount(Editor,{props:{owner:'MENU',ownerId:9},global:{stubs}})
it('shows where the execution API belongs and keeps auxiliary purposes available on a reference', async () => {
  api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',declared:false,endpoints:[],executionProvidedByReference:true}))
  const wrapper = mount(Editor, { props: { owner:'UI_ACTION', ownerId:7 }, global:{ stubs } })
  await flushPromises()
  expect(wrapper.text()).toContain('业务执行接口由引用目标维护')
  expect(wrapper.text()).not.toContain('关联缺失')
  const options = (wrapper.vm.$ as any).setupState.purposeOptions(11)
  expect(options.map((option: { value:string }) => option.value)).toEqual(['AUXILIARY_READ','REFERENCE_QUERY','VALIDATION','REFRESH'])
  wrapper.unmount()
})
beforeEach(()=>{vi.clearAllMocks();allowed.value=true;writeAllowed.value=true;identityScopeKey.value='actor-platform';context.value='v1';api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',declared:false,endpoints:[]}));api.saveApiDependencies.mockResolvedValue(undefined);api.listCarriers.mockResolvedValue([])})
it('distinguishes unmaintained from an explicit empty declaration and sends the revision',async()=>{const wrapper=mountEditor();await flushPromises();expect(wrapper.text()).toContain('关联缺失：尚未维护');await wrapper.findAll('button').find(b=>b.text()==='保存关联')!.trigger('click');await flushPromises();expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'3',declared:true,links:[]});wrapper.unmount()})
it('does not replace an unreadable dependency set with an empty editable set',async()=>{api.getApiDependencies.mockRejectedValue(new Error('denied'));const wrapper=mountEditor();await flushPromises();expect(wrapper.text()).toContain('关联读取失败');expect(wrapper.findAll('button').some(b=>b.text()==='保存关联')).toBe(false);wrapper.unmount()})
it('discards a delayed response after owner changes',async()=>{let resolve!:(value:unknown)=>void;api.getApiDependencies.mockReturnValueOnce(new Promise(done=>resolve=done));const wrapper=mountEditor();await wrapper.setProps({ownerId:10});await flushPromises();resolve(dependencyView({revision:'stale',declared:true,endpoints:[]}));await flushPromises();await wrapper.findAll('button').find(b=>b.text()==='保存关联')!.trigger('click');await flushPromises();expect(api.saveApiDependencies.mock.calls[0]![1]).toBe(10);expect(api.saveApiDependencies.mock.calls[0]![2].expectedRevision).toBe('3');wrapper.unmount()})
it('clears the editable snapshot when authorization changes',async()=>{const wrapper=mountEditor();await flushPromises();allowed.value=false;context.value='v2';await nextTick();await flushPromises();expect(wrapper.text()).toContain('无权读取关联');expect(wrapper.findAll('button').some(b=>b.text()==='保存关联')).toBe(false);wrapper.unmount()})

it('keeps an edited declaration and its revision through ordinary authorization refresh', async()=>{
  const wrapper=mountEditor(); await flushPromises(); (wrapper.vm.$ as any).setupState.declared=true
  context.value='v2'; await flushPromises()
  expect((wrapper.vm.$ as any).setupState.declared).toBe(true)
  expect(api.getApiDependencies).toHaveBeenCalledTimes(2)
  await wrapper.findAll('button').find(b=>b.text()==='保存关联')!.trigger('click');await flushPromises()
  expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'3',declared:true,links:[]})
  wrapper.unmount()
})

it('retains the draft while write is revoked and does not expose a save action', async()=>{
 const wrapper=mountEditor();await flushPromises();(wrapper.vm.$ as any).setupState.declared=true
 writeAllowed.value=false;context.value='v2';await flushPromises()
 expect(wrapper.findAll('button').some(b=>b.text()==='保存关联')).toBe(false)
 expect(api.saveApiDependencies).not.toHaveBeenCalled()
 writeAllowed.value=true;context.value='v3';await flushPromises()
 expect((wrapper.vm.$ as any).setupState.declared).toBe(true)
 expect(api.getApiDependencies).toHaveBeenCalledTimes(3)
 wrapper.unmount()
})

it('keeps the dependency draft after network failure but clears it after current read returns 403',async()=>{
 const wrapper=mountEditor();await flushPromises();(wrapper.vm.$ as any).setupState.declared=true
 api.getApiDependencies.mockRejectedValueOnce(new Error('network'));context.value='v2';await flushPromises()
 expect(wrapper.text()).toContain('草稿保留')
 expect(wrapper.findAll('button').find(b=>b.text()==='保存关联')!.attributes('disabled')).toBeDefined()
 await wrapper.findAll('button').find(b=>b.text()==='重新校验读取')!.trigger('click');await flushPromises()
 expect((wrapper.vm.$ as any).setupState.declared).toBe(true)
 api.getApiDependencies.mockRejectedValueOnce({response:{status:403}});context.value='v3';await flushPromises()
 expect(wrapper.text()).toContain('已清除草稿')
 expect((wrapper.vm.$ as any).setupState.snapshot).toBeUndefined()
 expect(api.saveApiDependencies).not.toHaveBeenCalled();wrapper.unmount()
})

it.each([{response:{status:403}},{status:404},{response:{status:401}}])('clears dependency selections on current read rejection %j',async failure=>{
 const wrapper=mountEditor();await flushPromises();(wrapper.vm.$ as any).setupState.declared=true
 api.getApiDependencies.mockRejectedValueOnce(failure);context.value='rejected';await flushPromises()
 expect(wrapper.text()).toContain('已清除草稿')
 expect((wrapper.vm.$ as any).setupState.snapshot).toBeUndefined()
 expect(wrapper.findAll('button').some(button=>button.text()==='保存关联')).toBe(false)
 expect(api.saveApiDependencies).not.toHaveBeenCalled();wrapper.unmount()
})

it('exposes deployment execution attributes for an associated API without another request',async()=>{
 const attributes={status:'REGISTERED',bindingId:'PermissionRead',variants:[]}
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'1',declared:true,endpoints:[{id:5,kind:'API_ENDPOINT',method:'GET',uri:'/sys/permissions',httpResource:attributes}]}))
 const wrapper=mount(Editor,{props:{owner:'MENU',ownerId:9},global:{stubs:{...stubs,
  'a-table':{props:['dataSource'],template:'<div><slot name="expandedRowRender" v-for="record in dataSource" :record="record" /></div>'},
  HttpResourceAttributesPanel:{name:'HttpResourceAttributesPanel',props:['attributes'],template:'<div />'},
 }}})
 await flushPromises();expect(wrapper.findComponent({name:'HttpResourceAttributesPanel'}).props('attributes')).toEqual(attributes)
 expect(api.listCarriers).toHaveBeenCalledWith('API_ENDPOINT',expect.objectContaining({limit:50,offset:0}));wrapper.unmount()
})

it('shows only the verified execution dependency for this button and scope, without governance access', async () => {
  writeAllowed.value = false
  const platformPoint = 'demo.usage.native.platform.generate.commit'
  const tenantPoint = 'demo.usage.native.tenant.generate.commit'
  const action = 'platform:demo:generate'
  const operation = (executionPoint: string, workloadCode: string): OperationResourceAttributes => ({
    status: 'REGISTERED', executionPoint, action, attributes: [], resourceType: 'job', coverage: 'DIRECT_ENTRY_ONLY', workloadDependencies: [
      { executionPoint, workloadCode, displayName: '测试数据生成服务', phase: 'SUBMIT' },
    ],
  })
  const variant = { bindingId: 'generate', scope: 'PLATFORM_OR_TENANT', method: 'POST', template: '/demo/commit',
    platformExecutionPoint: platformPoint, tenantExecutionPoint: tenantPoint, resourceExpression: 'job', credentialAdmission: 'FINAL_PEP',
    platformOperation: operation(platformPoint, 'demo-generator'), tenantOperation: operation(tenantPoint, 'tenant-service') }
  const link = { apiEndpointId: 7, purpose: 'EXECUTE', authorizationRelation: 'CURRENT_ACTION', businessAction: action,
    actualAction: action, validationStatus: 'VALID' }
  const setView = (validationStatus: string, variants: HttpResourceAttributes['variants'] = [variant], executionPoint: string | null = null) => {
    api.getApiDependencies.mockResolvedValue(dependencyView({ revision: '1', declared: true, links: [{ ...link, executionPoint, validationStatus }],
      endpoints: [{ id: 7, enabled: true, httpResource: { status: 'REGISTERED', attributesAvailable: true, variants } }] }))
  }
  setView('VALID')
  const wrapper = mount(Editor, { props: { owner: 'UI_ACTION', ownerId: 9 }, global: { stubs: { ...stubs,
    'a-table': { props: ['dataSource'], template: '<div><slot v-for="record in dataSource" name="expandedRowRender" :record="record" /></div>' },
  } } })
  await flushPromises()
  expect(wrapper.text()).toContain('测试数据生成服务（demo-generator）')
  expect(wrapper.text()).not.toContain('tenant-service')
  setView('UNRESOLVED')
  await wrapper.setProps({ ownerId: 10 })
  await flushPromises()
  expect(wrapper.text()).toContain('后台服务依赖声明未提供')
  expect(wrapper.text()).not.toContain('demo-generator')
  setView('VALID', [variant, { ...variant, bindingId: 'another' }])
  await wrapper.setProps({ ownerId: 11 })
  await flushPromises()
  expect(wrapper.text()).not.toContain('demo-generator')
  const commands = [{ commandKey: 'GENERATE', platformOperation: variant.platformOperation }]
  setView('VALID', [{ ...variant, executionCommands: commands }])
  await wrapper.setProps({ ownerId: 12 })
  await flushPromises()
  expect(wrapper.text()).not.toContain('demo-generator')
  setView('VALID', [{ ...variant, executionCommands: commands }], platformPoint)
  await wrapper.setProps({ ownerId: 13 })
  await flushPromises()
  expect(wrapper.text()).toContain('demo-generator')
  expect(api.listCarriers).not.toHaveBeenCalled()
  expect(api.saveApiDependencies).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('allows the dedicated association action without attribute-edit presentation and stops an open draft after withdrawal',async()=>{
 const visible=ref(new Set(['ui-action-api-dependencies-read','ui-action-api-dependencies-change']))
 const wrapper=mount(Editor,{props:{owner:'UI_ACTION',ownerId:9},global:{stubs,provide:{[resourcePresentationKey as symbol]:(key:string)=>visible.value.has(key)}}})
 await flushPromises();expect(wrapper.text()).toContain('保存关联')
 ;(wrapper.vm.$ as any).setupState.declared=true
 visible.value=new Set(['ui-action-api-dependencies-read']);await nextTick();await flushPromises()
 expect(wrapper.text()).not.toContain('保存关联')
 expect(api.saveApiDependencies).not.toHaveBeenCalled()
 wrapper.unmount()
})

it('loads existing APIs automatically and searches literal keywords and method while retaining selected candidates',async()=>{
 api.listCarriers.mockResolvedValue([{id:5,title:'用户列表',name:'users-list',method:'GET',uri:'/sys/users'}])
 const wrapper=mountEditor();await flushPromises()
 expect(api.listCarriers).toHaveBeenCalledWith('API_ENDPOINT',expect.objectContaining({limit:50,offset:0}))
 const state=(wrapper.vm.$ as any).setupState
 state.selected=[5];state.declared=true;state.query='/sys/users';state.method='GET'
 await state.search(0);expect(api.listCarriers).toHaveBeenLastCalledWith('API_ENDPOINT',{keyword:'/sys/users',method:'GET',limit:50,offset:0})
 api.listCarriers.mockResolvedValue([]);await state.search(50)
 expect(state.draftRows.some((row:any)=>row.id===5)).toBe(true)
 wrapper.unmount()
})
it('retains selection on version conflict and verification completion never resubmits',async()=>{
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.selected=[5];state.linkDrafts[5]=writeLink(5);state.declared=true
 api.saveApiDependencies.mockRejectedValueOnce({response:{status:409}})
 await state.save();expect(state.selected).toEqual([5]);expect(state.readReady).toBe(false);expect(wrapper.text()).toContain('草稿已保留')
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'4',declared:true,endpoints:[]}))
 window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed'));await flushPromises()
 expect(state.readReady).toBe(false);expect(state.selected).toEqual([5]);expect(api.saveApiDependencies).toHaveBeenCalledTimes(1)
 wrapper.unmount()
})
it('retains the draft for step-up and requires an explicit second save',async()=>{
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.selected=[5];state.linkDrafts[5]=writeLink(5);state.declared=true;api.saveApiDependencies.mockRejectedValueOnce({response:{status:428}})
 await state.save();expect(wrapper.text()).toContain('再次手动点击保存关联')
 window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed'));await flushPromises()
 expect(api.saveApiDependencies).toHaveBeenCalledTimes(1);expect(state.selected).toEqual([5])
 await state.save();expect(api.saveApiDependencies).toHaveBeenCalledTimes(2);wrapper.unmount()
})

it.each(['MENU','UI_ACTION'] as const)('stages cross-page table selections for %s without submitting until manual save',async owner=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',declared:true,endpoints:[]}))
 api.listCarriers.mockResolvedValue([{id:5,title:'接口五',method:'GET',uri:'/five',enabled:true}])
 const wrapper=mount(Editor,{props:{owner,ownerId:9},global:{stubs}});await flushPromises()
 const state=(wrapper.vm.$ as any).setupState
 state.openPicker();await flushPromises();state.choose([5])
 api.listCarriers.mockResolvedValue([{id:6,title:'接口六',method:'POST',uri:'/six',enabled:true}]);await state.search(50);state.choose([5,6])
 expect(state.pickerRows.map((r:any)=>r.id)).toEqual([5,6]);expect(state.selected).toEqual([])
 state.pickerOpen=false;expect(state.selected).toEqual([])
 state.openPicker();await flushPromises();expect(state.pickerIds).toEqual([])
 state.choose([6]);state.confirmPicker();expect(state.selected).toEqual([6]);expect(api.saveApiDependencies).not.toHaveBeenCalled()
 state.linkDrafts[6]=writeLink(6);await state.save();expect(api.saveApiDependencies).toHaveBeenCalledWith(owner,9,{expectedRevision:'3',declared:true,links:[writeLink(6)]});wrapper.unmount()
})
it('adds, replaces one selected association and removes multiple rows only in the draft',async()=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',declared:true,endpoints:[{id:1,title:'一'},{id:2,title:'二'}]}))
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.openPicker('add');state.choose([3]);state.confirmPicker();expect(state.selected).toEqual([1,2,3])
 state.checkedRows=[2];state.openPicker('edit');state.choose([4]);state.confirmPicker();expect(state.selected).toEqual([1,3,4])
 state.checkedRows=[1,4];state.removeRows();expect(state.selected).toEqual([3]);expect(api.saveApiDependencies).not.toHaveBeenCalled();wrapper.unmount()
})

it('adds a blank row and fills it through resource-name reference selection without saving',async()=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',declared:true,endpoints:[]}))
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.addRow();expect(state.pendingRows).toHaveLength(1);expect(state.pickerOpen).toBe(false)
 await state.save();expect(api.saveApiDependencies).not.toHaveBeenCalled();expect(state.error).toContain('资源名称')
 const id=state.pendingRows[0];state.rowQueries[id]='字典详情';state.referenceRow(id);await flushPromises();expect(state.pickerOpen).toBe(true);expect(api.listCarriers).toHaveBeenLastCalledWith('API_ENDPOINT',expect.objectContaining({keyword:'字典详情',offset:0}))
 state.choose([5]);state.confirmPicker();expect(state.pendingRows).toEqual([]);expect(state.selected).toEqual([5]);expect(api.saveApiDependencies).not.toHaveBeenCalled();wrapper.unmount()
})

it.each(['MENU','UI_ACTION'] as const)('reverse edits reuse complete %s dependencies and never submit automatically',async owner=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'8',declared:true,endpoints:[{id:1},{id:2}]}))
 const wrapper=mount(Editor,{props:{owner,ownerId:9,suggestedEndpoint:{id:3} as any},global:{stubs}});await flushPromises();expect(api.saveApiDependencies).not.toHaveBeenCalled()
 const state=(wrapper.vm.$ as any).setupState;expect(state.selected).toEqual([1,2,3]);state.linkDrafts[3]=writeLink(3);await state.save()
 expect(api.saveApiDependencies).toHaveBeenCalledWith(owner,9,{expectedRevision:'8',declared:true,links:[legacyLink(1),legacyLink(2),writeLink(3)]});wrapper.unmount()
})
it('reverse removal retains all other source dependencies and original revision',async()=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'8',declared:true,endpoints:[{id:1},{id:2}]}))
 const wrapper=mount(Editor,{props:{owner:'MENU',ownerId:9,removeEndpointId:1},global:{stubs}});await flushPromises();expect(api.saveApiDependencies).not.toHaveBeenCalled()
 await (wrapper.vm.$ as any).setupState.save();expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'8',declared:true,links:[legacyLink(2)]});wrapper.unmount()
})

it('keeps deployment-managed gesture when editing other edges and does not send a writable usage flag', async () => {
  api.getApiDependencies.mockResolvedValue(dependencyView({revision:'9', declared:true, optionalGestureEndpointIds:[21680], endpoints:[{id:21680,title:'个人视口'},{id:12,title:'普通读取'}]}))
  const wrapper=mount(Editor,{props:{owner:'UI_ACTION',ownerId:9736,removeEndpointId:21680},global:{stubs}})
  await flushPromises()
  const state=(wrapper.vm.$ as any).setupState
  expect(state.relationColumns.some((column:{key?:string}) => column.key==='purpose')).toBe(true)
  expect(state.isManagedGesture(21680)).toBe(true)
  state.checkedRows=[12,21680]
  state.removeRows()
  await state.save()
  expect(api.saveApiDependencies).toHaveBeenCalledWith('UI_ACTION',9736,{expectedRevision:'9',declared:true,links:[legacyLink(21680)]})
  wrapper.unmount()
})

const executionEndpoint={id:5,title:'编辑内容',method:'GET',uri:'/fixture/{id}/edit',enabled:true,httpResource:{status:'REGISTERED',variants:[{scope:'PLATFORM_OR_TENANT',platformOperation:{status:'REGISTERED',action:'fixture:update',executionPoint:'Fixture.editRead'},tenantOperation:{status:'REGISTERED',action:'tenant-fixture:update',executionPoint:'TenantFixture.editRead'}}]}}
it('uses current-scope mapping and requires explicit classification for a new relation',async()=>{
 api.listCarriers.mockResolvedValue([executionEndpoint])
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.openPicker('add');await flushPromises();state.choose([5]);state.confirmPicker()
 expect(state.actions(executionEndpoint)).toBe('fixture:update');expect(state.executionPoint(executionEndpoint)).toBe('Fixture.editRead')
 await state.save();expect(api.saveApiDependencies).not.toHaveBeenCalled();expect(state.error).toContain('明确调用用途')
 state.changeLink(5,{purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION'});await state.save()
 expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'3',declared:true,links:[{apiEndpointId:5,purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION',businessAction:'fixture:update'}]})
 wrapper.unmount()
})
it('includes metadata-only changes in dirty detection and retains rejected write drafts',async()=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'8',declared:true,endpoints:[executionEndpoint],links:[{apiEndpointId:5,purpose:'AUXILIARY_READ',authorizationRelation:'INDEPENDENT_ACTION',businessAction:'fixture:update',dependencyUsage:'REQUIRED',managed:false,validationStatus:'VALID',issue:null,actualAction:'fixture:update',executionPoint:'Fixture.editRead'}]}))
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 expect(state.dirty).toBe(false);state.changeLink(5,{authorizationRelation:'CURRENT_ACTION'});expect(state.dirty).toBe(true)
 api.saveApiDependencies.mockRejectedValueOnce({response:{status:422}});await state.save()
 expect(state.linkDrafts[5].authorizationRelation).toBe('CURRENT_ACTION');expect(state.selected).toEqual([5]);expect(state.dirty).toBe(true)
 expect(wrapper.text()).toContain('草稿已保留');wrapper.unmount()
})
it('preserves complete reverse-maintenance metadata and prevents managed changes',async()=>{
 const managed={apiEndpointId:5,purpose:'REFRESH',authorizationRelation:'INDEPENDENT_ACTION',businessAction:'fixture:update',dependencyUsage:'OPTIONAL_GESTURE',managed:true,validationStatus:'VALID',issue:null,actualAction:'fixture:update',executionPoint:'Fixture.editRead'}
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'9',declared:true,optionalGestureEndpointIds:[5],endpoints:[executionEndpoint,{id:6}],links:[managed,{...legacyLink(6),managed:false,dependencyUsage:'REQUIRED',validationStatus:'UNRESOLVED'}]}))
 const wrapper=mount(Editor,{props:{owner:'MENU',ownerId:9,removeEndpointId:6},global:{stubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.changeLink(5,{purpose:'EXECUTE',authorizationRelation:'CURRENT_ACTION'});expect(state.linkDrafts[5].purpose).toBe('REFRESH')
 state.checkedRows=[5];state.removeRows();expect(state.selected).toEqual([5]);await state.save()
 expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'9',declared:true,links:[{apiEndpointId:5,purpose:'REFRESH',authorizationRelation:'INDEPENDENT_ACTION',businessAction:'fixture:update',executionPoint:'Fixture.editRead'}]});wrapper.unmount()
})
it('shows and selects only the current tenant execution mapping',async()=>{
 api.getApiDependencies.mockResolvedValue(dependencyView({revision:'3',scope:'TENANT',declared:true,endpoints:[]}))
 api.listCarriers.mockResolvedValue([executionEndpoint]);const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 expect(state.actions(executionEndpoint)).toBe('tenant-fixture:update')
 state.selected=[5];state.changeLink(5,{purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION'})
 expect(state.linkDrafts[5].businessAction).toBe('tenant-fixture:update');wrapper.unmount()
})
it('does not replace a staged relationship while its save is in flight',async()=>{
 let complete!:()=>void;api.saveApiDependencies.mockReturnValueOnce(new Promise<void>(resolve=>{complete=resolve}))
 api.listCarriers.mockResolvedValue([executionEndpoint]);const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.selected=[5];state.changeLink(5,{purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION'});const saving=state.save();await flushPromises()
 state.pickerMode='all';state.pickerIds=[6];state.confirmPicker();expect(state.selected).toEqual([5])
 complete();await saving;wrapper.unmount()
})

it('does not resolve cross-scope or ambiguous registered variants into a selectable business action',async()=>{
 const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 const variant=executionEndpoint.httpResource.variants[0]
 expect(state.actualAction({...executionEndpoint,httpResource:{status:'REGISTERED',variants:[{...variant,scope:'TENANT'}]}})).toBeNull()
 expect(state.actualAction({...executionEndpoint,httpResource:{status:'REGISTERED',variants:[variant,variant]}})).toBeNull()
 expect(state.actualAction({...executionEndpoint,httpResource:{status:'AMBIGUOUS',variants:[variant]}})).toBeNull()
 expect(state.actualAction({...executionEndpoint,httpResource:{status:'REGISTERED',variants:[{...variant,platformOperation:{...variant.platformOperation,status:'UNREGISTERED'}}]}})).toBeNull()
 wrapper.unmount()
})

it('requires an explicit deployed command and retains it after a rejected save',async()=>{
 const operation=(action:string,executionPoint:string)=>({status:'REGISTERED',action,executionPoint})
 const endpoint={id:15,method:'POST',uri:'/control',enabled:true,httpResource:{status:'REGISTERED',variants:[{scope:'PLATFORM_OR_TENANT',executionCommands:[
  {commandKey:'PAUSE',platformOperation:operation('execution:pause','platform.pause'),tenantOperation:operation('tenant:pause','tenant.pause')},
  {commandKey:'RESUME',platformOperation:operation('execution:resume','platform.resume'),tenantOperation:operation('tenant:resume','tenant.resume')}
 ]}]}}
 api.listCarriers.mockResolvedValue([endpoint]);const wrapper=mountEditor();await flushPromises();const state=(wrapper.vm.$ as any).setupState
 state.selected=[15];state.changeLink(15,{purpose:'EXECUTE',authorizationRelation:'CURRENT_ACTION'})
 expect(state.actualAction(endpoint)).toBeNull();await state.save();expect(api.saveApiDependencies).not.toHaveBeenCalled()
 state.changeExecution(endpoint,'tenant.resume');expect(state.actualAction(endpoint)).toBeNull()
 state.changeExecution(endpoint,'platform.resume');expect(state.linkDrafts[15].businessAction).toBe('execution:resume')
 api.saveApiDependencies.mockRejectedValueOnce({response:{status:409}});await state.save()
 expect(api.saveApiDependencies).toHaveBeenCalledWith('MENU',9,{expectedRevision:'3',declared:true,links:[{apiEndpointId:15,purpose:'EXECUTE',authorizationRelation:'CURRENT_ACTION',businessAction:'execution:resume',executionPoint:'platform.resume'}]})
 expect(state.linkDrafts[15].executionPoint).toBe('platform.resume');expect(state.dirty).toBe(true)
 expect(wrapper.text()).toContain('草稿');wrapper.unmount()
})
