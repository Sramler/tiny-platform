import { mount, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { Button, Form, Input, Pagination, Table, Tag } from 'ant-design-vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import TenantUserManagementWorkspace from './TenantUserManagementWorkspace.vue'

enableAutoUnmount(afterEach)

function mountWorkspace() {
  const rows = ref([{ id: 9, username: 'alice', effectiveActive: true }])
  const guard = ref('')
  const search = vi.fn()
  const pageChange = vi.fn()
  const sizeChange = vi.fn()
  const sortChange = vi.fn()
  const recordAction = vi.fn()
  const Harness = defineComponent({
    setup() {
      return {
        TenantUserManagementWorkspace, rows, guard, username: ref(''), nameFilter: ref(''), pageChange, sizeChange, sortChange, search, recordAction,
        columns: [
          { dataIndex: 'index', title: '序号' }, { dataIndex: 'username', title: '用户名', sorter: true },
          { dataIndex: 'effectiveActive', title: '当前有效' }, { dataIndex: 'enabled', title: '是否启用' },
          { dataIndex: 'action', title: '操作' },
        ],
      }
    },
    template: `
      <component :is="TenantUserManagementWorkspace" v-model:username="username" v-model:name-filter="nameFilter" :guard="guard"
        title="租户用户列表" name-label="昵称" name-placeholder="请输入昵称" empty-text="当前租户无匹配用户"
        :rows="rows" :table="{ columns, onChange: sortChange }" :loading="false" :cell-copy="false"
        :pagination="{current: 2, pageSize: 10, total: 40}"
        @page-change="pageChange" @page-size-change="sizeChange" @search="search(username, nameFilter)">
        <template #toolbar><span>已选择租户</span></template>
        <template #actions="{record}"><button @click="recordAction(record.id)">查看</button></template>
      </component>`,
  })
  const wrapper = mount(Harness, {
    global: { plugins: [Button, Form, Input, Pagination, Table, Tag] },
    attachTo: document.body,
  })
  return { wrapper, rows, guard, search, pageChange, sizeChange, recordAction, sortChange }
}

describe('TenantUserManagementWorkspace', () => {
  it('maps search, sorting, selection of a row action and pagination to the owning page', async () => {
    const { wrapper, search, pageChange, sizeChange, recordAction, sortChange } = mountWorkspace()
    await wrapper.get('input[placeholder="请输入用户名"]').setValue('ali')
    await wrapper.get('input[placeholder="请输入昵称"]').setValue('运营')
    await wrapper.get('button.ant-btn-primary').trigger('click')
    expect(search).toHaveBeenCalledWith('ali', '运营')
    const table = wrapper.getComponent(Table)
    const row = table.get('tr[data-row-key="9"]')
    expect(row.text()).toContain('11')
    expect(row.text()).toContain('alice')
    expect(row.text()).toContain('是')
    expect(row.findAll('td')[3]?.text()).toBe('—')
    await row.get('button').trigger('click')
    expect(recordAction).toHaveBeenCalledWith(9)
    await table.get('.ant-table-column-sorters').trigger('click')
    expect(sortChange).toHaveBeenCalledOnce()
    await wrapper.get('.ant-pagination-next button').trigger('click')
    expect(pageChange).toHaveBeenCalledWith(3, 10)
    const pager = wrapper.getComponent(Pagination)
    pager.vm.$emit('showSizeChange', 1, 20)
    pager.vm.$emit('change', 1, 20)
    expect(sizeChange).toHaveBeenCalledExactlyOnceWith(1, 20)
    expect(pageChange).toHaveBeenCalledTimes(1)
  })

  it('removes the prior row and its actions when the target is unavailable and uses the shared empty state', async () => {
    const { wrapper, guard, rows } = mountWorkspace()
    expect(wrapper.find('tr[data-row-key="9"]').exists()).toBe(true)
    guard.value = '请选择目标租户'
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('请选择目标租户')
    expect(wrapper.findComponent(Table).exists()).toBe(false)
    expect(wrapper.text()).not.toContain('alice')
    rows.value = []
    guard.value = ''
    await wrapper.vm.$nextTick()
    expect(wrapper.getComponent(Table).text()).toContain('当前租户无匹配用户')
  })
})
