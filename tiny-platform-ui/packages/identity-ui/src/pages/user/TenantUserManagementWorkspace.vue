<script setup lang="ts" generic="Row extends { id: string | number }">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { TableProps, TablePaginationConfig } from 'ant-design-vue/es/table'
import { membershipStatusLabel } from '../../api/tenantMembership'
import { CopyOutlined } from '@ant-design/icons-vue'

const props = withDefaults(defineProps<{
  title: string
  rows: Row[]
  table: Pick<TableProps<Row>, 'columns' | 'rowSelection' | 'rowClassName' | 'customRow' | 'onChange' | 'onResizeColumn' | 'showSorterTooltip' | 'size'>
  pagination: TablePaginationConfig
  loading: boolean
  cellCopy: boolean
  canSearch?: boolean
  searchLabel?: string
  nameLabel: string
  namePlaceholder: string
  guard?: string
  emptyText?: string
}>(), { canSearch: true, searchLabel: '查询', emptyText: '暂无数据' })
const username = defineModel<string>('username', { required: true })
const nameFilter = defineModel<string>('nameFilter', { required: true })
const emit = defineEmits<{
  search: []
  reset: []
  copy: [value: unknown, label: string]
  pageChange: [page: number, size: number]
  pageSizeChange: [page: number, size: number]
}>()
defineSlots<{
  scopeFilter?: () => unknown
  toolbar: () => unknown
  actions: (props: { record: Row }) => unknown
  footer?: () => unknown
}>()
const tableContainer = ref<HTMLElement | null>(null)
const pager = ref<HTMLElement | null>(null)
const bodyHeight = ref(400)
let observer: ResizeObserver | undefined
function measure() {
  if (!tableContainer.value || !pager.value) return
  const header = tableContainer.value.querySelector<HTMLElement>('.ant-table-header')
  bodyHeight.value = Math.max(200, tableContainer.value.clientHeight - pager.value.clientHeight - (header?.clientHeight ?? 55))
}
onMounted(() => {
  measure()
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(measure)
    if (tableContainer.value) observer.observe(tableContainer.value)
    if (pager.value) observer.observe(pager.value)
  }
  window.addEventListener('resize', measure)
})
onBeforeUnmount(() => {
  observer?.disconnect()
  window.removeEventListener('resize', measure)
})
watch(() => [props.guard, props.table.size, props.loading, props.pagination.pageSize], () => nextTick(measure))
function changePage(page: number, size: number) {
  if (size !== props.pagination.pageSize) emit('pageSizeChange', page, size)
  else emit('pageChange', page, size)
}
const locale = computed(() => ({
  emptyText: props.emptyText,
  ...(props.table.showSorterTooltip ? { triggerDesc: '点击降序', triggerAsc: '点击升序', cancelSort: '取消排序' } : {}),
}))
const booleanFields = new Set(['effectiveActive', 'enabled', 'accountNonExpired', 'accountNonLocked', 'credentialsNonExpired'])
</script>

<template>
  <div class="tenant-user-management-workspace" data-workspace="tenant-user-management">
    <div class="form-container">
      <a-form layout="inline">
        <slot name="scopeFilter" />
        <a-form-item label="用户名">
          <a-input v-model:value="username" placeholder="请输入用户名" />
        </a-form-item>
        <a-form-item :label="nameLabel">
          <a-input v-model:value="nameFilter" :placeholder="namePlaceholder" />
        </a-form-item>
        <a-form-item>
          <a-button v-if="canSearch" type="primary" @click="emit('search')">{{ searchLabel }}</a-button>
          <a-button class="reset-button" @click="emit('reset')">重置</a-button>
        </a-form-item>
      </a-form>
    </div>
    <div class="toolbar-container">
      <div class="table-title">{{ title }}</div>
      <div class="table-actions"><slot name="toolbar" /></div>
    </div>
    <div ref="tableContainer" class="table-container">
      <div class="table-scroll-container">
        <div v-if="guard" class="table-empty-state">{{ guard }}</div>
        <a-table v-else v-bind="table" class="selection-enabled-table" :data-source="rows" :loading="loading"
          :pagination="false" :row-key="row => String(row.id)" bordered :scroll="{ x: 1500, y: bodyHeight }" :locale="locale">
          <template #bodyCell="{ column, record, index }">
            <template v-if="column.dataIndex === 'index'">{{ ((pagination.current ?? 1) - 1) * (pagination.pageSize ?? 10) + index + 1 }}</template>
            <div v-else-if="column.dataIndex === 'action'" class="action-buttons">
              <slot name="actions" :record="record as Row" />
            </div>
            <a-tag v-else-if="booleanFields.has(String(column.dataIndex)) && typeof record[String(column.dataIndex)] === 'boolean'" :color="record[String(column.dataIndex)] ? 'green' : 'red'">
              {{ record[String(column.dataIndex)] ? '是' : '否' }}
            </a-tag>
            <span v-else-if="booleanFields.has(String(column.dataIndex))">—</span>
            <span v-else-if="column.dataIndex === 'membershipStatus'">{{ membershipStatusLabel(record.membershipStatus) }}</span>
            <template v-else>
              <span class="cell-text">{{ record[String(column.dataIndex)] ?? '-' }}</span>
              <CopyOutlined v-if="cellCopy && column.dataIndex" class="cell-copy-icon"
                @click.stop="emit('copy', record[String(column.dataIndex)], String(column.title || ''))" />
            </template>
          </template>
        </a-table>
      </div>
      <div ref="pager" class="pagination-container">
        <div class="pagination-left"><slot name="footer" /></div>
        <a-pagination v-bind="pagination" :locale="{ items_per_page: '条/页' }" @change="changePage" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.tenant-user-management-workspace, .table-container, .table-scroll-container {
  display: flex; flex: 1; flex-direction: column; min-height: 0;
}
.form-container, .toolbar-container { border-bottom: 1px solid #f0f0f0; }
.form-container { padding: 24px; }
.toolbar-container { padding: 8px 24px; }
.reset-button { margin-left: 8px; }
.toolbar-container, .table-actions, .pagination-container, .pagination-left, .action-buttons { display: flex; align-items: center; }
.toolbar-container, .pagination-container { justify-content: space-between; }
.table-title { font-size: 16px; font-weight: 600; }
.table-actions { flex-wrap: wrap; gap: 12px; }
.pagination-left { gap: 8px; }
.action-buttons { justify-content: center; gap: 4px; }
.table-scroll-container { overflow: auto; padding-bottom: 12px; }
.table-empty-state { padding: 32px 24px; color: #595959; text-align: center; }
.pagination-container { min-height: 56px; padding: 12px 24px; border-top: 1px solid #f0f0f0; background: #fff; }
.cell-text { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cell-copy-icon { position: absolute; right: 4px; top: 50%; transform: translateY(-50%); cursor: pointer; opacity: 0; }
:deep(td:hover) .cell-copy-icon { opacity: 1; }
@media (max-width: 960px) {
  .form-container, .toolbar-container, .pagination-container { padding-left: 16px; padding-right: 16px; }
  .toolbar-container, .pagination-container { flex-wrap: wrap; gap: 8px; }
}
</style>
