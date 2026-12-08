import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
const api=vi.hoisted(()=>({list:vi.fn(),workloads:vi.fn(),detail:vi.fn(),propose:vi.fn(),approve:vi.fn(),revoke:vi.fn()}))
vi.mock('../../../api/workload-sources',()=>({workloadSourcesApi:api}))
const user=ref<any>({id:'1481',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1'})
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user})}))
import WorkloadSources from './WorkloadSources.vue'
let wrapper: ReturnType<typeof mount>
const candidate={principalId:'demo-generator',headRevision:3,sourceId:'source-current',generation:2,revision:1,status:'ACTIVE',startsAt:'2026-01-01T00:00:00Z',endsAt:'2026-12-01T00:00:00Z',allowedActions:['revoke'],conditionalActions:['propose']}
const proposal={proposalId:'proposal',sourceId:'new-source',principalId:'demo-generator',expectedHeadRevision:3,policyEpoch:30,proposerId:1481,definitionSha256:'a'.repeat(64),startsAt:candidate.startsAt,endsAt:candidate.endsAt,expiresAt:candidate.endsAt,status:'PENDING',grants:[],allowedActions:['approve']}
const create=()=>wrapper=mount(WorkloadSources,{props:{allowPropose:true,allowApprove:true,allowRevoke:true},global:{stubs:{'a-card':{template:'<div><slot/></div>'},'a-form':{template:'<div><slot/></div>'},'a-form-item':{template:'<div><slot/></div>'},'a-space':{template:'<div><slot/></div>'},'a-alert':{props:['message'],template:'<p>{{message}}</p>'},'a-button':{props:['disabled'],template:'<button :disabled="disabled"><slot/></button>'}, 'a-table':{props:['dataSource','columns'],template:'<table><tbody><tr v-for="row in dataSource"><td v-for="column in columns"><slot name="bodyCell" :record="row" :column="column"/><span v-if="column.dataIndex">{{row[column.dataIndex]}}</span></td></tr></tbody></table>'},'a-modal':true,PolicyConditionEditor:true}}})
beforeEach(()=>{vi.clearAllMocks();user.value={id:'1481',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1'};api.workloads.mockResolvedValue({items:[candidate],actions:[{action:'platform:demo:usage:generate',resourceType:'dataset',attributes:[]}]});api.list.mockResolvedValue([proposal]);api.detail.mockResolvedValue(proposal);api.propose.mockResolvedValue(proposal);api.approve.mockResolvedValue({receiptId:'receipt'});api.revoke.mockResolvedValue({receiptId:'receipt'})})
afterEach(()=>wrapper?.unmount())
const state=()=>wrapper.vm as any
function draft(){state().principal='demo-generator';state().startsAt='2026-11-16T10:00';state().endsAt='2026-11-16T10:30';state().grants=[{scopeType:'PLATFORM',scopeId:null,action:'platform:demo:usage:generate',resourceType:'dataset',conditionDocument:'{"kind":"constant","value":false}'}]}
it('binds chosen workload head and preserves a challenged draft without automatically replaying',async()=>{
 create();await flushPromises();draft();api.propose.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:workload-source:propose'}}});await state().propose();await flushPromises();expect(api.propose).toHaveBeenCalledTimes(1);expect(state().grants).toHaveLength(1);expect(wrapper.text()).toContain('再手动确认提交');window.dispatchEvent(new CustomEvent('tiny:operation-verification-complete'));await flushPromises();expect(api.propose).toHaveBeenCalledTimes(1);await state().propose();expect(api.propose).toHaveBeenCalledTimes(2);expect(api.propose.mock.calls[1][0]).toMatchObject({principalId:'demo-generator',expectedHeadRevision:3})
})
it('does not offer or call writes without both presentation and current object capabilities',async()=>{
 create();await flushPromises();draft();await wrapper.setProps({allowPropose:false,allowApprove:false,allowRevoke:false});state().selected=proposal;state().revokeTarget=candidate;state().reason='cleanup';await state().propose();await state().approve();await state().revoke();expect(api.propose).not.toHaveBeenCalled();expect(api.approve).not.toHaveBeenCalled();expect(api.revoke).not.toHaveBeenCalled()
})
it('binds approval to reviewed proposal and exact revocation target and retains conflicts',async()=>{
 create();await flushPromises();await state().detail(proposal);await state().approve();expect(api.approve).toHaveBeenCalledWith(proposal);state().revokeTarget={...candidate};state().reason='cleanup';api.revoke.mockRejectedValueOnce({response:{status:409}});await state().revoke();expect(api.revoke).toHaveBeenCalledWith(candidate,'cleanup');expect(state().revokeTarget.sourceId).toBe('source-current');expect(state().reason).toBe('cleanup');expect(wrapper.text()).toContain('当前草稿已保留')
})
it('clears old identity drafts and rejects delayed catalogue responses',async()=>{
 create();await flushPromises();draft();user.value={...user.value,id:'3289'};await flushPromises();expect(state().principal).toBe('');expect(state().grants).toEqual([]);expect(api.propose).not.toHaveBeenCalled()
})
it('loads the explicit platform scope and waits for a selected tenant before querying tenant candidates',async()=>{
 create();await flushPromises();expect(api.workloads).toHaveBeenLastCalledWith({targetScopeType:'PLATFORM'});
 const count=api.workloads.mock.calls.length;state().changeCatalogueScope('TENANT');await flushPromises();expect(api.workloads).toHaveBeenCalledTimes(count);expect(state().candidates).toEqual([]);expect(wrapper.text()).toContain('请选择目标租户');
 state().changeCatalogueScope('TENANT',42);await flushPromises();expect(api.workloads).toHaveBeenLastCalledWith({targetScopeType:'TENANT',targetScopeId:42});
 state().principal='demo-generator';state().addGrant();expect(state().grants[0]).toMatchObject({scopeType:'TENANT',scopeId:42});
})
it('preserves dirty grants on a scope change until the user explicitly discards the draft',async()=>{
 create();await flushPromises();draft();const before=JSON.stringify(state().grants);const count=api.workloads.mock.calls.length;
 state().changeCatalogueScope('TENANT',42);await flushPromises();expect(state().targetScopeType).toBe('PLATFORM');expect(JSON.stringify(state().grants)).toBe(before);expect(api.workloads).toHaveBeenCalledTimes(count);expect(wrapper.text()).toContain('请先提交或明确放弃草稿');expect(api.propose).not.toHaveBeenCalled();
 state().discardDraft();state().changeCatalogueScope('TENANT',42);await flushPromises();expect(state().grants).toEqual([]);expect(api.workloads).toHaveBeenLastCalledWith({targetScopeType:'TENANT',targetScopeId:42});
})
it('ignores a delayed catalogue from a previously selected scope',async()=>{
 create();await flushPromises();let finish!:(value:any)=>void;api.workloads.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve}));
 state().changeCatalogueScope('TENANT',42);await flushPromises();state().changeCatalogueScope('PLATFORM');await flushPromises();
 finish({items:[{...candidate,principalId:'stale-tenant-workload'}],actions:[]});await flushPromises();expect(state().targetScopeType).toBe('PLATFORM');expect(state().candidates[0].principalId).toBe('demo-generator');expect(state().actions).toHaveLength(1);
})
it('does not clear a draft or switch target scope while a submission is pending',async()=>{
 create();await flushPromises();draft();state().busy=true;state().discardDraft();state().changeCatalogueScope('TENANT',42);await flushPromises();expect(state().targetScopeType).toBe('PLATFORM');expect(state().grants).toHaveLength(1);
})

it('renders flattened current source details and identifies a workload with no current source',async()=>{
 create();await flushPromises();expect(wrapper.text()).toContain('ACTIVE');expect(wrapper.text()).toContain(candidate.endsAt);expect(wrapper.text()).toContain('2');
 api.workloads.mockResolvedValueOnce({items:[{...candidate,sourceId:null,generation:null,status:null,endsAt:null,allowedActions:[]}],actions:[]});await state().load();await flushPromises();expect(wrapper.text()).toContain('未建立来源');
})

it('submits an explicit standing proposal for platform test data generation', async () => {
  create()
  await flushPromises()
  draft()
  state().untilRevoked = true
  state().endsAt = ''
  await state().propose()
  expect(api.propose).toHaveBeenCalledWith(expect.objectContaining({
    principalId: 'demo-generator',
    untilRevoked: true,
    endsAt: null,
    grants: [expect.objectContaining({ scopeType: 'PLATFORM', scopeId: null, action: 'platform:demo:usage:generate' })],
  }))
})
