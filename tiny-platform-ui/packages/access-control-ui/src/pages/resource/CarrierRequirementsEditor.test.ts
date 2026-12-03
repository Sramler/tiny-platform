import { resourcePresentationKey } from '../../composables/resourcePresentation'
import { mount, flushPromises } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ read: vi.fn(), write: vi.fn(), search: vi.fn() }))
const context = ref('v1')
const permitted = ref(true)
vi.mock('../../composables/useCarrierAuthorization', () => ({ useCarrierAuthorization: () => ({
  context, identityScopeKey: ref('account-platform'),
  allows: () => permitted.value,
  capture: () => { const original = context.value; return () => permitted.value && original === context.value },
}) }))
vi.mock('@tiny-platform/access-control-ui/api/carrier', () => ({ getCarrierRequirements: api.read, replaceCarrierRequirements: api.write }))
vi.mock('@tiny-platform/access-control-ui/api/permission', () => ({ getPermissionOptions: api.search }))
vi.mock('ant-design-vue', () => ({ message: { success: vi.fn() } }))
import Editor from './CarrierRequirementsEditor.vue'
const stubs = {
  'a-spin': { template: '<div><slot /></div>' },
  'a-alert': { props: ['message'], template: '<div>{{ message }}</div>' },
  'a-button': { props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
  'a-select': { name: 'a-select', props: ['options'], emits: ['search'], template: '<input @input="$emit(\'search\', $event.target.value)" />' }, 'a-input-number': true, 'a-checkbox': true,
}
beforeEach(() => { vi.clearAllMocks(); context.value = 'v1'; permitted.value = true; api.write.mockResolvedValue(undefined) })
it('composes all remaining groups and negations without submitting independently', async () => {
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,group:2,negated:true},{requiredPermissionId:8,group:4,negated:false}]})
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 expect(wrapper.vm.change()).toBeUndefined()
 await wrapper.find('input[type="checkbox"]').setValue(true);wrapper.vm.removeRow();await nextTick()
 expect(wrapper.vm.change()).toEqual({expectedRevision:'3',values:[{requiredPermissionId:8,group:4,negated:false}]})
 expect(wrapper.text()).not.toContain('保存完整要求');expect(api.write).not.toHaveBeenCalled();wrapper.unmount()
})
it('discards in-flight reads on authorization loss',async()=>{
 let resolve!: (value:unknown)=>void
 api.read.mockReturnValue(new Promise(done=>{resolve=done}))
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}})
 permitted.value=false;context.value='v2';await nextTick()
 resolve({revision:'3',values:[{requiredPermissionId:7,group:0,negated:false}]});await flushPromises()
 expect(wrapper.findAll('.requirement-row')).toHaveLength(0);expect(wrapper.vm.canAddRow).toBe(false);wrapper.unmount()
})
it('does not compose an empty replacement after a denied read',async()=>{
 api.read.mockRejectedValue(new Error('denied'))
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 expect(wrapper.text()).toContain('无法读取完整权限要求');expect(wrapper.vm.change()).toBeUndefined();expect(wrapper.vm.canAddRow).toBe(false);wrapper.unmount()
})
it('retains draft across transient read failure and requires successful revalidation',async()=>{
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,group:0,negated:false}]})
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 await wrapper.find('input[type="checkbox"]').setValue(true);wrapper.vm.removeRow()
 api.read.mockRejectedValueOnce(new Error('network'));context.value='v2';await flushPromises()
 expect(wrapper.vm.change).toThrow('未完成读取校验');expect(wrapper.vm.dirty).toBe(true)
 await wrapper.findAll('button').find(b=>b.text()==='重新校验读取')!.trigger('click');await flushPromises()
 expect(wrapper.vm.change()).toEqual({expectedRevision:'3',values:[]});expect(api.write).not.toHaveBeenCalled();wrapper.unmount()
})
it.each([{response:{status:403}},{status:404},{response:{status:401}}])('clears current data on denied revalidation %j',async failure=>{
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,group:0,negated:false}]})
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 api.read.mockRejectedValueOnce(failure);context.value='rejected';await flushPromises()
 expect(wrapper.text()).toContain('已清除草稿');expect(wrapper.findAll('.requirement-row')).toHaveLength(0);expect(wrapper.vm.canAddRow).toBe(false);wrapper.unmount()
})
it('keeps conflicting drafts until explicit reload without replaying a write',async()=>{
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,group:0,negated:false}]})
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 await wrapper.find('input[type="checkbox"]').setValue(true);wrapper.vm.removeRow();wrapper.vm.rejectConflict();await nextTick()
 expect(wrapper.vm.change).toThrow('未完成读取校验');expect(wrapper.vm.dirty).toBe(true)
 api.read.mockResolvedValue({revision:'4',values:[{requiredPermissionId:8,group:1,negated:true}]});context.value='v2';await flushPromises()
 expect(wrapper.vm.change).toThrow('未完成读取校验')
 await wrapper.findAll('button').find(b=>b.text()==='放弃草稿并读取最新要求')!.trigger('click');await flushPromises()
 expect(wrapper.vm.dirty).toBe(false);expect(wrapper.vm.change()).toBeUndefined()
 await wrapper.find('input[type="checkbox"]').setValue(true);wrapper.vm.removeRow()
 expect(wrapper.vm.change()).toEqual({expectedRevision:'4',values:[]});expect(api.write).not.toHaveBeenCalled();wrapper.unmount()
})
it('detects revision drift without overwriting draft',async()=>{
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,group:0,negated:false}]})
 const wrapper=mount(Editor,{props:{carrierId:1,kind:'UI_ACTION' as const,embedded:true},global:{stubs}});await flushPromises()
 await wrapper.find('input[type="checkbox"]').setValue(true);wrapper.vm.removeRow()
 api.read.mockResolvedValue({revision:'4',values:[{requiredPermissionId:8,group:0,negated:false}]});context.value='v2';await flushPromises()
 expect(wrapper.vm.dirty).toBe(true);expect(wrapper.vm.change).toThrow('未完成读取校验');expect(wrapper.findAll('.requirement-row')).toHaveLength(0);wrapper.unmount()
})
it('shows only plain read-only details outside the resource form',async()=>{
 api.read.mockResolvedValue({revision:'3',values:[{requiredPermissionId:7,permissionCode:'resource:read',permissionName:'读取资源',group:2,negated:true}]})
 const wrapper=mount(Editor,{props:{...{carrierId:1,kind:'UI_ACTION' as const,embedded:true},embedded:false,readonly:true},global:{stubs}});await flushPromises()
 expect(wrapper.text()).toContain('读取资源 (resource:read)');expect(wrapper.text()).toContain('是');expect(wrapper.find('input').exists()).toBe(false)
 wrapper.vm.addRow();expect(wrapper.findAll('.requirement-row')).toHaveLength(1)
 expect(wrapper.text()).not.toContain('保存完整要求');expect(api.write).not.toHaveBeenCalled();wrapper.unmount()
})
