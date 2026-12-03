import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { describe,it,expect,vi,beforeEach } from 'vitest'
const mocks=vi.hoisted(()=>({identity:{user:null as any},read:vi.fn(),write:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>mocks.identity}))
vi.mock('@tiny-platform/access-control-ui/api/role',()=>({getGrantCondition:mocks.read,writeGrantConditions:mocks.write}))
vi.mock('ant-design-vue',()=>({message:{error:vi.fn(),success:vi.fn()}}))
import DataScope from './DataScope.vue'
const view={roleId:'10',permissionId:'20',revision:'4',conditionDocument:'{"kind":"constant","value":false}',attributes:[]}
const stubs={AForm:{template:'<form @submit.prevent="$emit(\'finish\')"><slot/></form>'},AFormItem:{template:'<div><slot/></div>'},AInput:{props:['value'],template:'<input :value="value" @input="$emit(\'update:value\',$event.target.value)" />'},AButton:{props:['htmlType'],template:'<button :type="htmlType || \'button\'"><slot/></button>'},ATextarea:{props:['value','readonly'],template:'<textarea :value="value" :readonly="readonly" @input="$emit(\'update:value\',$event.target.value)" />'},AAlert:{props:['message'],template:'<p>{{message}}</p>'}}
beforeEach(()=>{vi.clearAllMocks();mocks.identity.user=ref({id:'7',activeScopeType:'TENANT',activeScopeId:'21',permissionsVersion:'1',authorities:['access:grant-condition:view','access:grant-condition:write']});mocks.read.mockResolvedValue(view);mocks.write.mockResolvedValue({grants:[],removedPermissionIds:[]})})
async function read(wrapper:any){await wrapper.findAll('input')[0].setValue('10');await wrapper.findAll('input')[1].setValue('20');await flushPromises();await wrapper.find('form').trigger('submit');await flushPromises()}
describe('native condition browser',()=>{
 it('does not inherit READ from WRITE or old data-scope authority',async()=>{mocks.identity.user.value.authorities=['access:grant-condition:write','system:datascope:view'];const wrapper=mount(DataScope,{global:{stubs}});await flushPromises();expect(wrapper.find('form').exists()).toBe(false);expect(mocks.read).not.toHaveBeenCalled()})
 it('preserves false predicate and CAS while retrying a failed write with original UUID',async()=>{const wrapper=mount(DataScope,{global:{stubs}});await read(wrapper);mocks.write.mockRejectedValueOnce(new Error('network'));await wrapper.findAll('button')[1].trigger('click');await flushPromises();const first=mocks.write.mock.calls[0];await wrapper.findAll('button')[1].trigger('click');await flushPromises();expect(mocks.write.mock.calls[1]).toEqual(first);expect(first[1].additions).toEqual([{permissionId:'20',expectedRevision:'4',conditionDocument:view.conditionDocument}]);wrapper.unmount()})
 it('invalidates loaded source after authorization version changes',async()=>{const wrapper=mount(DataScope,{global:{stubs}});await read(wrapper);expect(wrapper.find('textarea').exists()).toBe(true);mocks.identity.user.value.permissionsVersion='2';await flushPromises();expect(wrapper.find('textarea').exists()).toBe(false);wrapper.unmount()})
})
