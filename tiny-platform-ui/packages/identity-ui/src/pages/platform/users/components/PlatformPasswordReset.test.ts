import { mount, flushPromises } from '@vue/test-utils'
import { ref } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
import { Form, InputPassword, Checkbox, Button } from 'ant-design-vue'
const api=vi.hoisted(()=>({read:vi.fn(),write:vi.fn()}))
const user=ref<any>(), visible=ref(true)
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user})}))
vi.mock('../usePlatformUserPresentation',()=>({usePlatformUserPresentation:()=>({visible:()=>visible.value})}))
vi.mock('@tiny-platform/identity-ui/api/nativeIdentity',async original=>({...await original<any>(),readPlatformPasswordReset:api.read,resetPlatformPassword:api.write}))
import Editor from './PlatformPasswordReset.vue'
const context={subjectId:'1481',scopeType:'PLATFORM',tenantId:null,permissionsVersion:'v1'}
const view={...context,userId:'3288',credentialId:'71',generation:'4',realmKey:'GLOBAL',state:'ACTIVE',sharedAcrossScopes:true}
const block={template:'<div><slot /></div>'}
const stubs={'a-form':Form,'a-form-item':block,'a-input-password':InputPassword,'a-checkbox':Checkbox,'a-button':Button,'a-alert':{props:['message'],template:'<div>{{message}}</div>'}}
const mountEditor=()=>mount(Editor,{props:{userId:'3288'},global:{stubs}})
beforeEach(()=>{vi.clearAllMocks();visible.value=true;user.value={userId:'1481',activeScopeType:'PLATFORM',activeTenantId:null,activeScopeId:null,permissionsVersion:'v1',authorities:['platform:identity:password:read','platform:identity:password:reset']};api.read.mockResolvedValue({...view});api.write.mockResolvedValue({...context,targetUserId:'3288',affectedRealm:'GLOBAL',targetRequiresRelogin:true})})
async function fill(wrapper:ReturnType<typeof mountEditor>){await flushPromises();const passwords=wrapper.findAll('input[type="password"]');await passwords[0]!.setValue('temporary-password-2026');await passwords[1]!.setValue('temporary-password-2026');await wrapper.find('input[type="checkbox"]').setValue(true)}
it('submits a target-bound generation command only after password confirmation and clears secrets on success',async()=>{const wrapper=mountEditor();await fill(wrapper);await wrapper.find('form').trigger('submit');await flushPromises();expect(api.write).toHaveBeenCalledWith('3288',expect.objectContaining({expectedCredentialId:'71',expectedGeneration:'4',newPassword:'temporary-password-2026',confirmAccountChange:true}));expect(wrapper.text()).toContain('目标账号需要重新登录');expect(wrapper.find('input[type="password"]').exists()).toBe(false);wrapper.unmount()})
it('clears password fields and disables submission after independent reset authority is revoked',async()=>{const wrapper=mountEditor();await fill(wrapper);user.value={...user.value,authorities:['platform:identity:password:read']};await flushPromises();expect((wrapper.find('input[type="password"]').element as HTMLInputElement).value).toBe('');expect(wrapper.find('button[type="submit"]').attributes('disabled')).toBeDefined();expect(api.write).not.toHaveBeenCalled();wrapper.unmount()})
it('clears target state when read projection disappears or exact scope changes and rejects late precheck responses',async()=>{let resolve!:(value:unknown)=>void;api.read.mockReturnValueOnce(new Promise(done=>resolve=done));const wrapper=mountEditor();user.value={...user.value,activeScopeType:'TENANT',activeTenantId:'21',activeScopeId:'21'};await flushPromises();resolve({...view});await flushPromises();expect(wrapper.find('form').exists()).toBe(false);expect(wrapper.emitted('close')).toBeTruthy();expect(api.write).not.toHaveBeenCalled();wrapper.unmount()})
it('does not report success or automatically retry an unconfirmed network result and erases passwords',async()=>{api.write.mockRejectedValueOnce(new Error('network'));const wrapper=mountEditor();await fill(wrapper);await wrapper.find('form').trigger('submit');await flushPromises();expect(wrapper.text()).toContain('重置结果未确认');expect(wrapper.text()).not.toContain('密码已重置');expect(wrapper.find('input[type="password"]').exists()).toBe(false);expect(api.write).toHaveBeenCalledTimes(1);wrapper.unmount()})
it('rejects self targets before making a precheck request',async()=>{const wrapper=mount(Editor,{props:{userId:'1481'},global:{stubs}});await flushPromises();expect(api.read).not.toHaveBeenCalled();expect(wrapper.find('form').exists()).toBe(false);wrapper.unmount()})

it('does not send an unmatched or unconfirmed password command',async()=>{const wrapper=mountEditor();await flushPromises();await wrapper.findAll('input[type="password"]')[0]!.setValue('temporary-password-2026');await wrapper.find('form').trigger('submit');await flushPromises();expect(wrapper.text()).toContain('匹配的确认密码');expect(api.write).not.toHaveBeenCalled();wrapper.unmount()})

it('preserves new-password draft separately from verification and requires a second manual submit',async()=>{
 api.write.mockRejectedValueOnce({response:{status:428,data:{code:'OPERATION_VERIFICATION_REQUIRED',action:'platform:identity:password:reset'}}})
 const wrapper=mountEditor();await fill(wrapper);await wrapper.find('form').trigger('submit');await flushPromises()
 expect(wrapper.text()).toContain('新密码和确认草稿仅保留在当前表单')
 expect(wrapper.emitted('close')).toBeUndefined()
 expect((wrapper.find('input[type="password"]').element as HTMLInputElement).value).toBe('temporary-password-2026')
 expect((wrapper.find('input[type="checkbox"]').element as HTMLInputElement).checked).toBe(true)
 window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed')); await flushPromises()
 expect(api.write).toHaveBeenCalledTimes(1)
 await wrapper.find('form').trigger('submit'); await flushPromises()
 expect(api.write).toHaveBeenLastCalledWith('3288',expect.objectContaining({expectedCredentialId:'71',expectedGeneration:'4',newPassword:'temporary-password-2026'}))
 expect(api.write.mock.calls[1][1]).not.toHaveProperty('secret')
 wrapper.unmount()
})
it.each([401,403,428])('clears new-password secrets for a nonchallenge %s response',async status=>{
 api.write.mockRejectedValueOnce({response:{status,data:{code:'RECENT_TOTP_REQUIRED'}}})
 const wrapper=mountEditor();await fill(wrapper);await wrapper.find('form').trigger('submit');await flushPromises()
 expect(wrapper.find('input[type="password"]').exists()).toBe(false)
 expect(api.write).toHaveBeenCalledTimes(1);wrapper.unmount()
})
