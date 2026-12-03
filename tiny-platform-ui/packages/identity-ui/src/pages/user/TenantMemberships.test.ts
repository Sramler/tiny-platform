import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { ref, reactive, nextTick, type Ref } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { Alert, Button, Card, Form, Input, Modal, Pagination, Space, Table } from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ list: vi.fn(), join: vi.fn(), change: vi.fn(), batch: vi.fn(), shown: ['memberships','tenant-membership-suspend','tenant-membership-resume','tenant-membership-remove'], identity: { user: null as unknown } }))
vi.mock('../../api/tenantMembership', () => ({ listTenantMemberships: mocks.list, joinTenantMembership: mocks.join, changeTenantMembership: mocks.change, changeTenantMemberships: mocks.batch }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks.identity }))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({ useUiActionProjection: () => ({ visible: (key: string) => mocks.shown.includes(key) }) }))
import TenantMemberships from './TenantMemberships.vue'
enableAutoUnmount(afterEach)
const member = { membershipId: '9007199254740993', userId: '10', tenantId: '21', status: 'ACTIVE', revision: '0' }
let user: Ref<Record<string, unknown>>
beforeEach(() => {
  vi.clearAllMocks(); mocks.shown = reactive(['memberships','tenant-membership-suspend','tenant-membership-resume','tenant-membership-remove'])
  user = ref({ id: '7', activeScopeType: 'TENANT', activeTenantId: '21', activeScopeId: '21', permissionsVersion: 'v1', authorities: ['identity:membership:list', 'identity:membership:suspend', 'identity:membership:resume', 'identity:membership:remove'] })
  mocks.identity.user = user
  mocks.list.mockResolvedValue({ items: [member], total: 1 })
  mocks.change.mockResolvedValue({ ...member, status: 'SUSPENDED', revision: '1' })
})
function render() { return mount(TenantMemberships, { attachTo: document.body, global: { components: { AAlert: Alert, AButton: Button, ACard: Card, AForm: Form, AFormItem: Form.Item, AInput: Input, AModal: Modal, APagination: Pagination, ASpace: Space, ATable: Table } } }) }
function button(label: string) { const result = Array.from(document.querySelectorAll('button')).find(node => node.textContent?.replace(/\s/g, '') === label); if (!result) throw new Error(`Missing button ${label}`); return result }
afterEach(() => { document.body.innerHTML = '' })
it('identifies the tenant and every account before removing active and suspended members together', async () => {
  const suspended = { ...member, membershipId: '32', revision: '4', userId: '12', status: 'SUSPENDED' }
  mocks.list.mockResolvedValue({ items: [member, suspended], total: 2 })
  render()
  await flushPromises()
  document.querySelector<HTMLInputElement>('thead input[type="checkbox"]')!.click()
  await nextTick()
  button('批量退出').click()
  await nextTick()
  const dialog = document.querySelector('[role="dialog"]')!
  expect(dialog.textContent).toContain('目标租户：租户 ID 21')
  expect(Array.from(dialog.querySelectorAll('li'), item => item.textContent)).toEqual(['账号 ID 10', '账号 ID 12'])
  expect(mocks.batch).not.toHaveBeenCalled()
  button('移出').click()
  await flushPromises()
  expect(mocks.batch).toHaveBeenCalledWith([member, suspended], 'remove')
})
it('submits an existing account in the current tenant and invalidates later drafts on a tenant switch', async () => {
  mocks.shown.push('tenant-membership-join')
  user.value.authorities = ['identity:membership:list', 'identity:membership:join']
  mocks.join.mockResolvedValue(member)
  render()
  await flushPromises()
  button('添加已有账号').click()
  await nextTick()
  const dialog = document.querySelector('[role="dialog"]')!
  expect(dialog.textContent).toContain('目标租户：租户 ID 21')
  const input = dialog.querySelector('input')!
  input.value = '10'
  input.dispatchEvent(new Event('input', { bubbles: true }))
  await nextTick()
  button('添加').click()
  await flushPromises()
  expect(mocks.join).toHaveBeenCalledWith('10')
  button('添加已有账号').click()
  await nextTick()
  const staleConfirm = button('添加')
  user.value = { ...user.value, activeTenantId: '22', activeScopeId: '22' }
  await flushPromises()
  staleConfirm.click()
  expect(document.querySelector('[role="dialog"]')).toBeNull()
  expect(mocks.join).toHaveBeenCalledTimes(1)
})
it('submits the exact displayed member and revision only after confirmation', async () => {
  render(); await flushPromises()
  button('暂停资格').click(); await nextTick(); expect(mocks.change).not.toHaveBeenCalled()
  button('确定').click(); await flushPromises()
  expect(mocks.change).toHaveBeenCalledWith(member, 'suspend')
})
it('clears a pending confirmation when authorization context changes', async () => {
  render(); await flushPromises(); button('暂停资格').click(); await nextTick()
  user.value = { ...user.value, activeTenantId: '22', activeScopeId: '22', authorities: [] }; await flushPromises()
  expect(document.querySelector('.ant-modal-wrap')).toBeNull()
  expect(mocks.change).not.toHaveBeenCalled()
})
it('discards a late list response after switching tenant', async () => {
  let resolve!: (value: unknown) => void; mocks.list.mockReturnValueOnce(new Promise(done => { resolve = done }))
  const wrapper = render(); await nextTick(); user.value = { ...user.value, activeTenantId: '22', activeScopeId: '22', authorities: [] }; await flushPromises()
  resolve({ items: [member], total: 1 }); await flushPromises()
  expect(wrapper.text()).not.toContain('暂停资格'); expect(wrapper.text()).toContain('请切换到目标租户')
})
it('preserves a new pending join when an older join returns after switching away and back', async () => {
  mocks.shown.push('tenant-membership-join')
  user.value.authorities = ['identity:membership:list', 'identity:membership:join']
  mocks.list.mockResolvedValue({ items: [], total: 0 })
  let finishOld!: (value: typeof member) => void
  let finishCurrent!: (value: typeof member) => void
  mocks.join.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
    .mockImplementationOnce(() => new Promise(resolve => { finishCurrent = resolve }))
  render()
  await flushPromises()
  async function startJoin(accountId: string) {
    button('添加已有账号').click()
    await nextTick()
    const input = document.querySelector<HTMLInputElement>('[role="dialog"] input')!
    input.value = accountId
    input.dispatchEvent(new Event('input', { bubbles: true }))
    await nextTick()
    button('添加').click()
    await nextTick()
  }
  await startJoin('10')
  user.value = { ...user.value, activeTenantId: '22', activeScopeId: '22' }
  await flushPromises()
  user.value = { ...user.value, activeTenantId: '21', activeScopeId: '21' }
  await flushPromises()
  await startJoin('11')
  finishOld(member)
  await flushPromises()
  const input = document.querySelector<HTMLInputElement>('[role="dialog"] input')!
  expect(input.value).toBe('11')
  expect(input.disabled).toBe(true)
  expect(mocks.join.mock.calls).toEqual([['10'], ['11']])
  finishCurrent({ ...member, userId: '11' })
  await flushPromises()
  expect(document.querySelector('[role="dialog"]')).toBeNull()
})

it('retains self membership in the list without offering any single or batch lifecycle command', async () => {
  mocks.list.mockResolvedValue({ items: [{ ...member, userId: '7' }], total: 1 })
  const wrapper = render()
  await flushPromises()
  const row = wrapper.get('tbody tr')
  expect(row.text()).toContain('7')
  expect(row.findAll('button')).toHaveLength(0)
  expect(row.get('input[type="checkbox"]').attributes('disabled')).toBeDefined()
})
it('rejects a response carrying another tenant and hides mutations without their action', async () => {
  mocks.list.mockResolvedValue({ items: [{ ...member, tenantId: '22' }], total: 1 })
  user.value.authorities = ['identity:membership:list']
  const wrapper = render(); await flushPromises()
  expect(wrapper.text()).toContain('成员上下文已变化'); expect(wrapper.text()).not.toContain('暂停资格')
})

it('sends selected memberships as one atomic batch with their displayed revisions', async () => {
  const second = { ...member, membershipId: '9007199254740994', userId: '12', revision: '3' }
  mocks.list.mockResolvedValue({ items: [member, second], total: 2 }); mocks.batch.mockResolvedValue([])
  render(); await flushPromises()
  const selectAll = document.querySelector('thead input[type="checkbox"]') as HTMLInputElement
  expect(selectAll).not.toBeNull(); selectAll.click(); await flushPromises()
  expect((button('批量暂停') as HTMLButtonElement).disabled).toBe(false)
  button('批量暂停').click(); await nextTick(); button('确定').click(); await flushPromises()
  expect(mocks.batch).toHaveBeenCalledWith([member, second], 'suspend'); expect(mocks.change).not.toHaveBeenCalled()
})

it('requires the existing explicit query presentation as well as list authority', async () => {
  mocks.shown=[]; const wrapper=render(); await flushPromises(); expect(mocks.list).not.toHaveBeenCalled(); expect(wrapper.text()).not.toContain('暂停资格')
})
it('opens the member list through a selected member function with its independent list permission', async () => {
  mocks.shown = ['tenant-membership-remove']
  const wrapper = render(); await flushPromises()
  expect(mocks.list).toHaveBeenCalled()
  expect(wrapper.text()).toContain('批量退出')
  user.value = { ...user.value, authorities: ['identity:membership:remove'] }
  await flushPromises()
  expect(wrapper.text()).not.toContain('批量退出')
})
it('query presentation does not enable lifecycle writes, and a write presentation does not replace business permission', async () => {
  mocks.shown=['memberships']; const wrapper=render();await flushPromises();expect(mocks.list).toHaveBeenCalled();expect(wrapper.text()).not.toContain('暂停资格');expect(wrapper.text()).not.toContain('批量退出');wrapper.unmount()
  mocks.shown=['memberships','tenant-membership-suspend'];user.value.authorities=['identity:membership:list'];const second=render();await flushPromises();expect(second.text()).not.toContain('暂停资格');expect(mocks.change).not.toHaveBeenCalled()
})

it('withdraws a pending confirmation when its formal presentation is revoked without sending a write',async()=>{
 render();await flushPromises();button('暂停资格').click();await nextTick();
 mocks.shown.splice(mocks.shown.indexOf('tenant-membership-suspend'),1);await flushPromises();
 expect(document.querySelector('.ant-modal-wrap')).toBeNull();expect(mocks.change).not.toHaveBeenCalled();
})
