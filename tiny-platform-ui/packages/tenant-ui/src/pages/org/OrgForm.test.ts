import { ref } from 'vue'
import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { beforeEach, afterEach, expect, it, vi } from 'vitest'
import { Form, FormItem, Input, InputNumber, Modal, Select, SelectOption, TreeSelect } from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ create: vi.fn(), update: vi.fn(), read: vi.fn(), identity: { user: null as any } }))
vi.mock('@tiny-platform/tenant-ui/api/org', () => ({ createOrg: mocks.create, updateOrg: mocks.update, getOrganizationDefinition: mocks.read }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks.identity }))
import OrgForm from './OrgForm.vue'
enableAutoUnmount(afterEach)
beforeEach(() => { vi.clearAllMocks(); mocks.identity.user=ref({id:'7',activeScopeType:'TENANT',activeScopeId:'21',permissionsVersion:'v1',authorities:['workforce:organization:create','workforce:organization:edit','workforce:organization-definition:read']}); mocks.read.mockResolvedValue({id:'7',tenantId:'21',revision:'4',definition:{parentId:'9007199254740993',code:'CHILD',name:'Child',unitType:'DEPT',sortOrder:0,status:'ACTIVE'}}); mocks.create.mockResolvedValue({}); mocks.update.mockResolvedValue({}) })
afterEach(() => { document.body.innerHTML = '' })
function render(mode: 'create' | 'edit' = 'create') { return mount(OrgForm, { attachTo: document.body, props: { open: true, mode, orgData: { ...(mode === 'edit' ? { id: '7' } : {}), parentId: '9007199254740993', code: 'CHILD', name: 'Child', unitType: 'DEPT' }, treeData: [{ id: '9007199254740993', tenantId: '21', parentId: null, unitType: 'ORG', code: 'PARENT', name: 'Parent', sortOrder: 0, status: 'ACTIVE', createdAt: '', createdBy: null, updatedAt: '' }] }, global: { components: { AModal: Modal, AForm: Form, AFormItem: FormItem, AInput: Input, AInputNumber: InputNumber, ASelect: Select, ASelectOption: SelectOption, ATreeSelect: TreeSelect } } }) }
function submit() { const button = document.querySelector('.ant-modal-footer .ant-btn-primary') as HTMLButtonElement; expect(button).not.toBeNull(); button.click() }
it('keeps canonical parent IDs and supported organization types in a create request', async () => { const wrapper=render(); await flushPromises(); const inputs=document.querySelectorAll<HTMLInputElement>('input.ant-input'); inputs[0]!.value='CHILD'; inputs[0]!.dispatchEvent(new Event('input',{bubbles:true})); inputs[1]!.value='Child'; inputs[1]!.dispatchEvent(new Event('input',{bubbles:true})); await flushPromises(); submit(); await flushPromises(); expect(mocks.create).toHaveBeenCalledWith(expect.objectContaining({expectedRevision:'ABSENT',definition:expect.objectContaining({ parentId: '9007199254740993', unitType: 'DEPT',status:'ACTIVE' })})) })
it('does not dispatch a pending validated write after the form is destroyed', async () => { const wrapper = render(); await flushPromises(); submit(); wrapper.unmount(); await flushPromises(); expect(mocks.create).not.toHaveBeenCalled(); expect(mocks.update).not.toHaveBeenCalled() })
it('keeps the displayed parent ID in an update request', async () => { render('edit'); await flushPromises(); submit(); await flushPromises(); expect(mocks.update).toHaveBeenCalledWith('7', expect.objectContaining({expectedRevision:'4',definition:expect.objectContaining({parentId:'9007199254740993',code:'CHILD',unitType:'DEPT'})})) })
it('does not load or write an edit definition without independent read permission', async () => {
  mocks.identity.user.value.authorities=['workforce:organization:edit']
  render('edit');await flushPromises();submit();await flushPromises()
  expect(mocks.read).not.toHaveBeenCalled();expect(mocks.update).not.toHaveBeenCalled()
})
it('discards a controlled definition loaded under a previous permission version', async () => {
  let resolve!:(value:unknown)=>void
  mocks.read.mockReturnValueOnce(new Promise(done=>{resolve=done}))
  render('edit');await flushPromises()
  mocks.identity.user.value={...mocks.identity.user.value,permissionsVersion:'v2',authorities:[]};await flushPromises()
  resolve({id:'7',tenantId:'21',revision:'4',definition:{parentId:null,code:'CHILD',name:'Child',unitType:'DEPT',sortOrder:0,status:'ACTIVE'}});await flushPromises()
  submit();await flushPromises();expect(mocks.update).not.toHaveBeenCalled()
})
