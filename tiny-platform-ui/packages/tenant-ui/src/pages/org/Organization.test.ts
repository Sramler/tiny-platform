import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { ref, nextTick } from 'vue'
import { beforeEach, afterEach, expect, it, vi } from 'vitest'
import { Button, Descriptions, DescriptionsItem, Empty, Modal, Spin, Table, Tag, Tooltip, Tree, Form, FormItem, InputNumber, Switch } from 'ant-design-vue'
const mocks = vi.hoisted(() => ({ tree: vi.fn(), members: vi.fn(), remove: vi.fn(), identity: { user: null as any } }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => mocks.identity }))
vi.mock('@tiny-platform/tenant-ui/api/org', () => ({ getOrgTree: mocks.tree, listUnitAffiliations: mocks.members, deleteOrg: mocks.remove, getOrganizationDefinition: vi.fn(), writeOrganizationAffiliation: vi.fn() }))
import Organization from './Organization.vue'
enableAutoUnmount(afterEach)
const row = { id: '9007199254740993', tenantId: '21', parentId: null, name: '可见组织', code: 'VISIBLE', unitType: 'ORG', status: 'ACTIVE', sortOrder: 1, createdAt: '2026-10-03T10:00:00', children: [] }
beforeEach(() => {
  vi.clearAllMocks()
  mocks.identity.user = ref({ id: '7', activeTenantId: '21', activeScopeId: '21', activeScopeType: 'TENANT', permissionsVersion: 'v1', authorities: ['workforce:organization:list'] })
  mocks.tree.mockResolvedValue([row]); mocks.members.mockResolvedValue([])
})
afterEach(() => { Modal.destroyAll(); document.body.innerHTML = '' })
function render() { return mount(Organization, { attachTo: document.body, global: { components: { AButton: Button, ADescriptions: Descriptions, ADescriptionsItem: DescriptionsItem, AEmpty: Empty, AModal: Modal, ASpin: Spin, ATable: Table, ATag: Tag, ATooltip: Tooltip, ATree: Tree, AForm: Form, AFormItem: FormItem, AInputNumber: InputNumber, ASwitch: Switch } } }) }
it('requires the independent list action rather than the old organization administrator authority', async () => {
  mocks.identity.user.value.authorities = ['system:org:list', 'system:org:manage']
  const wrapper = render(); await flushPromises()
  expect(mocks.tree).not.toHaveBeenCalled(); expect(wrapper.text()).toContain('workforce:organization:list')
})
it('preserves a large string node ID and does not implicitly read legacy memberships', async () => {
  const wrapper = render(); await flushPromises()
  await wrapper.find('.ant-tree-node-content-wrapper').trigger('click'); await flushPromises()
  expect(wrapper.find('.detail-title').text()).toContain(row.name)
  expect(mocks.members).not.toHaveBeenCalled(); expect(wrapper.text()).not.toContain('成员列表')
})
it('discards an old tenant response after context switching', async () => {
  let resolve!: (value: unknown) => void
  mocks.tree.mockReturnValueOnce(new Promise(done => { resolve = done }))
  const wrapper = render(); await nextTick()
  mocks.identity.user.value = { ...mocks.identity.user.value, activeTenantId: '22', activeScopeId: '22', authorities: [] }; await flushPromises()
  resolve([row]); await flushPromises()
  expect(wrapper.text()).not.toContain(row.name)
})
it('clears selected rows and reloads on a permission version change', async () => {
  const wrapper = render(); await flushPromises()
  await wrapper.find('.ant-tree-node-content-wrapper').trigger('click'); await flushPromises()
  mocks.tree.mockResolvedValue([]); mocks.identity.user.value.permissionsVersion = 'v2'; await flushPromises()
  expect(mocks.tree).toHaveBeenCalledTimes(2); expect(wrapper.text()).not.toContain(row.name)
})
it('rejects an organization scope even if the list action is present', async () => {
  mocks.identity.user.value.activeScopeType = 'ORG'
  render(); await flushPromises(); expect(mocks.tree).not.toHaveBeenCalled()
})
