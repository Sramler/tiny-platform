import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import WorkflowBusinessStartDialog from '@tiny-platform/workflow-ui/business-start-dialog'
import { configureWorkflowUi, type WorkflowPrincipal } from '@tiny-platform/workflow-ui/host'

const TextInput = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
const PasswordInput = defineComponent({ props: ['value'], emits: ['update:value'], template: '<input type="password" :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
const TextArea = defineComponent({ props: ['value'], emits: ['update:value'], template: '<textarea :value="value" @input="$emit(\'update:value\', $event.target.value)" />' })
const Select = defineComponent({ props: ['value', 'options'], emits: ['update:value'], template: '<select :value="value" @change="$emit(\'update:value\', $event.target.value)"><option value="">Choose</option><option v-for="item in options" :key="item.value" :value="item.value">{{item.label}}</option></select>' })
const baseline = { templateAssetId: '5', templateVersion: '1', templateKey: 'standard', templateSha256: 'b'.repeat(64) }
const Modal = defineComponent({ props: ['open'], emits: ['ok', 'cancel'], template: '<div v-if="open"><slot/><button data-confirm @click="$emit(\'ok\')">确认</button></div>' })
let principal: WorkflowPrincipal
const request = { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() }
function dialog(key = 'platform_tenant_onboarding') {
  return mount(WorkflowBusinessStartDialog, { props: { open: true, submitting: false, definition: { id: 'definition-1', key, name: 'Governed business', version: 3 } as never },
    global: { stubs: { 'a-modal': Modal, 'a-select': Select, 'a-input': TextInput, 'a-input-password': PasswordInput, 'a-textarea': TextArea, 'a-form': { template: '<div><slot/></div>' },
      'a-form-item': { template: '<div><slot/></div>' }, 'a-space': { template: '<div><slot/></div>' }, 'a-button': { template: '<button><slot/></button>' }, 'a-alert': { props: ['message'], template: '<span>{{message}}</span>' } } } })
}
async function fill(wrapper: ReturnType<typeof dialog>, input: Record<string, unknown>) {
  const inputs = wrapper.findAll('input'); await inputs[0]!.setValue('REQUEST-1'); await inputs[1]!.setValue('Business request')
  const areas = wrapper.findAll('textarea'); await areas[0]!.setValue('Explicit request reason'); await areas[1]!.setValue(JSON.stringify(input))
}
beforeEach(() => { principal = { id: '7', userId: '7', activeScopeType: 'PLATFORM', permissionsVersion: 'generation-1' }; vi.clearAllMocks();request.get.mockImplementation(async (url) => url === '/platform/tenant-baselines' ? {total:1,page:0,size:20,items:[baseline]} : {publication:baseline,payload:{templateKind:'TENANT_BASELINE',schemaVersion:1}});request.post.mockImplementation(async (_url,input,config) => {
    expect(config.params.phase).toBe('PREPARE');
    const {initialAdminPassword: _password,initialAdminConfirmPassword: _confirmation,...fields}=input;
    return {success:true,prepared:{confirmationId:'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',processDefinitionId:'definition-1',scopeType:'PLATFORM',recordTenantId:null,inputHash:'a'.repeat(64),preview:{...fields,...(_password?{initialAdministratorCredential:'已由服务端受限准备'}:{})}}}
  });
  configureWorkflowUi({ request, getCurrentPrincipal: () => principal, getCurrentUser: async () => ({ id: '7', username: 'admin' }) }) })
describe('PBAC business input confirmation', () => {
  it('keeps onboarding credentials outside JSON/preview and clears them immediately after submission', async () => {
    const wrapper = dialog(); await fill(wrapper, { tenantCode: 'new-tenant', templateAssetId: '5', templateVersion: '1' })
    await wrapper.findAll('button').find(button=>button.text()==='查询已发布租户基线')!.trigger('click');await flushPromises();await wrapper.get('select').setValue('5:1');await wrapper.findAll('button').find(button=>button.text()==='读取并采用完整基线')!.trigger('click');await flushPromises();
    expect(request.get).toHaveBeenCalledWith('/platform/tenant-baselines/5',{params:{version:'1'}});
    const passwords = wrapper.findAll('input[type="password"]'); await passwords[0]!.setValue('secret-only-submit'); await passwords[1]!.setValue('secret-only-submit')
    await wrapper.get('[data-confirm]').trigger('click'); await flushPromises(); expect(wrapper.text()).toContain('受限准备'); expect(wrapper.text()).not.toContain('secret-only-submit')
    expect(wrapper.emitted('submit')).toBeUndefined(); await wrapper.get('[data-confirm]').trigger('click')
    expect(request.post).toHaveBeenCalledWith('/process/start',expect.objectContaining({initialAdminPassword:'secret-only-submit',initialAdminConfirmPassword:'secret-only-submit'}),expect.objectContaining({params:expect.objectContaining({phase:'PREPARE'})}));
    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({confirmationId:'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'})
    expect((wrapper.findAll('input[type="password"]')[0]!.element as HTMLInputElement).value).toBe(''); wrapper.unmount()
  })
  it('rejects confirmation after a principal authorization version change', async () => {
    const wrapper = dialog('platform_role_baseline_change'); await fill(wrapper, { roleId: '9', expectedRevision: '4' }); await wrapper.get('[data-confirm]').trigger('click'); await flushPromises()
    principal.permissionsVersion = 'generation-2'; await wrapper.get('[data-confirm]').trigger('click')
    expect(wrapper.emitted('submit')).toBeUndefined(); expect(wrapper.text()).toContain('身份、作用域或授权版本已变化'); wrapper.unmount()
  })
  it('rejects nested credential JSON rather than including a hidden secret in the submitted input', async () => {
    const wrapper = dialog('platform_config_change'); await fill(wrapper, { nested: [{ clientSecret: 'hidden-secret' }] }); await wrapper.get('[data-confirm]').trigger('click')
    expect(wrapper.emitted('submit')).toBeUndefined(); expect(wrapper.text()).toContain('专用密码字段'); wrapper.unmount()
  })
  it('does not accept a browser supplied template digest without the controlled native read', async () => {
    const wrapper=dialog();await fill(wrapper,{tenantCode:'new-tenant',templateAssetId:'5',templateVersion:'1',templateSha256:'b'.repeat(64)});
    await wrapper.get('[data-confirm]').trigger('click');expect(request.post).not.toHaveBeenCalled();expect(wrapper.text()).toContain('请读取明确的已发布基线');wrapper.unmount()
  })
  it('does not adopt a template read after the principal changes', async () => {
    const wrapper=dialog();await fill(wrapper,{tenantCode:'new-tenant'});await wrapper.findAll('button').find(button=>button.text()==='查询已发布租户基线')!.trigger('click');await flushPromises();await wrapper.get('select').setValue('5:1');
    let resolveRead:(value:unknown)=>void=()=>{};request.get.mockImplementationOnce(()=>new Promise(resolve=>{resolveRead=resolve}));await wrapper.findAll('button').find(button=>button.text()==='读取并采用完整基线')!.trigger('click');
    principal.permissionsVersion='generation-2';resolveRead({publication:baseline,payload:{templateKind:'TENANT_BASELINE'}});await flushPromises();
    expect(wrapper.findAll('textarea')[1]!.element.value).not.toContain('templateSha256');wrapper.unmount()
  })

})
