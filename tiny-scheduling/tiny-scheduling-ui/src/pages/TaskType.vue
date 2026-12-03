<template>
  <div class="content-container" style="position: relative;">
    <div class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="编码">
            <a-input v-model:value="query.code" placeholder="请输入编码" />
          </a-form-item>
          <a-form-item label="名称">
            <a-input v-model:value="query.name" placeholder="请输入名称" />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="handleSearch">搜索</a-button>
            <a-button class="ml-2" @click="handleReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">任务类型列表</div>
        <div class="table-actions">
          <a-button v-if="canCreate" type="link" @click="handleCreate" class="toolbar-btn">
            <template #icon>
              <PlusOutlined />
            </template>
            新建
          </a-button>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="handleRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
        </div>
      </div>

      <div class="table-container">
        <div class="table-scroll-container">
          <a-table
            class="bottom-pagination-table"
            :columns="columns"
            :data-source="dataSource"
            :loading="loading"
            :pagination="false"
            :row-selection="{ selectedRowKeys, onChange: onSelectChange }"
            :scroll="{ x: 'max-content' }"
            row-key="id"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'enabled'">
                <a-tag :color="record.enabled ? 'green' : 'red'">
                  {{ record.enabled ? '启用' : '禁用' }}
                </a-tag>
              </template>
              <template v-if="column.key === 'action'">
                <a-space>
                  <a-button v-if="canUpdate" type="link" size="small" @click="handleEdit(record)">编辑</a-button>
                  <a-popconfirm v-if="canDelete" title="确定要删除吗？" @confirm="handleDelete(record)">
                    <a-button type="link" danger size="small">删除</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
        <div class="pagination-container">
          <a-pagination
            v-model:current="pagination.current"
            :page-size="pagination.pageSize"
            :total="pagination.total"
            :show-size-changer="pagination.showSizeChanger"
            :page-size-options="pagination.pageSizeOptions"
            :show-total="pagination.showTotal"
            :locale="{ items_per_page: '条/页' }"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
          />
        </div>
      </div>
    </div>

    <!-- 任务类型表单弹窗 -->
    <a-modal
      v-model:open="formVisible"
      :confirm-loading="saving"
      :title="formTitle"
      :width="700"
      @ok="handleSubmit"
      @cancel="handleCancel"
    >
      <a-form :model="formData" :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="编码" required>
          <a-input v-model:value="formData.code" placeholder="请输入编码（唯一）" />
        </a-form-item>
        <a-form-item label="名称" required>
          <a-input v-model:value="formData.name" placeholder="请输入名称" />
        </a-form-item>
        <a-form-item label="描述">
          <a-textarea v-model:value="formData.description" :rows="3" placeholder="请输入描述" />
        </a-form-item>
        <a-form-item label="执行器" extra="选择当前作用域下获准查看的已注册执行器">
          <a-select
            v-model:value="formData.executor"
            placeholder="请选择执行器"
            allow-clear
            style="width: 100%"
            :options="executorOptions"
          />
        </a-form-item>
        <a-form-item label="参数Schema">
          <a-textarea v-model:value="formData.paramSchema" :rows="4" placeholder="请输入JSON格式的参数Schema" />
        </a-form-item>
        <a-form-item label="默认超时(秒)">
          <a-input-number v-model:value="formData.defaultTimeoutSec" :min="0" style="width: 100%" />
        </a-form-item>
        <a-form-item label="默认最大重试">
          <a-input-number v-model:value="formData.defaultMaxRetry" :min="0" style="width: 100%" />
        </a-form-item>
        <a-form-item label="是否启用">
          <a-switch v-model:checked="formData.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { message } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { Key } from 'ant-design-vue/es/_util/type'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { taskTypeList, createTaskType, updateTaskType, deleteTaskType, getExecutors, getTaskType } from '@tiny-platform/scheduling-ui/api'
import { throttle } from '../utils'
import { extractErrorFromAxios } from '../utils'
import { useSchedulingHost } from '../host'

const schedulingHost = useSchedulingHost()
const can = (verb: string) => {
  const user = schedulingHost.getCurrentUser()
  if (!user) return false
  const platform = user.activeScopeType === 'PLATFORM'
  const tenant = schedulingHost.getActiveTenantId()
  if (platform ? user.activeScopeId != null || user.activeTenantId != null || tenant != null
    : user.activeScopeType !== 'TENANT' || tenant == null || String(user.activeScopeId) !== String(tenant) || String(user.activeTenantId) !== String(tenant)) return false
  return schedulingHost.getAuthorities().includes(`${platform ? 'platform:' : ''}scheduling:task-type:${verb}`)
}
const canCreate = computed(() => can('create'))
const canUpdate = computed(() => can('edit') && can('read'))
const canDelete = computed(() => can('delete'))
const saving = ref(false)
let pendingCommand: {key:string; id:string} | null = null
const commandId = (key: string) => {
  if (pendingCommand?.key !== key) pendingCommand = {key, id:crypto.randomUUID()}
  return pendingCommand.id
}

const loading = ref(false)
const refreshing = ref(false)
const formVisible = ref(false)
const formTitle = ref('新建任务类型')
const selectedRowKeys = ref<number[]>([])
const dataSource = ref<any[]>([])
const executorOptions = ref<{ value: string; label: string }[]>([])
let executorGeneration = 0
let dataGeneration = 0
let detailGeneration = 0
let disposed = false

const query = reactive({
  code: '',
  name: '',
})

const formData = reactive({
  id: undefined as string | number | undefined,
  revision: '',
  code: '',
  name: '',
  description: '',
  executor: '',
  paramSchema: '',
  defaultTimeoutSec: 0,
  defaultMaxRetry: 0,
  enabled: true,
})

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (total: number) => `共 ${total} 条`,
})

const columns: ColumnsType<any> = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 80 },
  { title: '编码', dataIndex: 'code', key: 'code', width: 150 },
  { title: '名称', dataIndex: 'name', key: 'name' },
  { title: '描述', dataIndex: 'description', key: 'description' },
  { title: '执行器', dataIndex: 'executor', key: 'executor', width: 150 },
  { title: '默认超时(秒)', dataIndex: 'defaultTimeoutSec', key: 'defaultTimeoutSec', width: 120 },
  { title: '默认最大重试', dataIndex: 'defaultMaxRetry', key: 'defaultMaxRetry', width: 120 },
  { title: '状态', key: 'enabled', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 180 },
  { title: '操作', key: 'action', width: 150, fixed: 'right' as const },
]

const loadExecutors = async () => {
  if (disposed) return
  const generation = ++executorGeneration
  executorOptions.value = []
  try {
    const list = await getExecutors()
    if (disposed || generation !== executorGeneration) return
    executorOptions.value = (Array.isArray(list) ? list : []).map((id: string) => ({ value: id, label: id }))
  } catch (e) {
    if (!disposed && generation === executorGeneration) executorOptions.value = []
  }
}

const loadData = async () => {
  const generation = ++dataGeneration
  dataSource.value = []
  pagination.total = 0
  loading.value = true
  try {
    const params = {
      current: pagination.current,
      pageSize: pagination.pageSize,
      ...query,
    }
    const res = await taskTypeList(params)
    if (disposed || generation !== dataGeneration) return
    dataSource.value = res.records
    pagination.total = Number(res.total ?? 0)
  } catch (error: any) {
    if (!disposed && generation === dataGeneration) message.error(extractErrorFromAxios(error, '加载数据失败'))
  } finally {
    if (!disposed && generation === dataGeneration) loading.value = false
  }
}

const handleSearch = throttle(() => {
  pagination.current = 1
  loadData()
}, 500)

const handleReset = throttle(() => {
  query.code = ''
  query.name = ''
  pagination.current = 1
  loadData()
}, 500)

const handleRefresh = throttle(() => {
  refreshing.value = true
  loadData().finally(() => {
    refreshing.value = false
  })
}, 500)

const handlePageChange = (page: number) => {
  pagination.current = page || 1
  loadData()
}

const handlePageSizeChange = (_current: number, size: number) => {
  pagination.pageSize = size || 10
  pagination.current = 1
  loadData()
}

const onSelectChange = (keys: Key[]) => {
  selectedRowKeys.value = keys.map((k) => Number(k)).filter((k) => !Number.isNaN(k))
}

const handleCreate = () => {
  pendingCommand = null
  ++detailGeneration
  if (!canCreate.value) {
    message.warning('当前账户没有调度配置管理权限')
    return
  }
  formTitle.value = '新建任务类型'
  Object.assign(formData, {
    id: undefined,
    code: '',
    name: '',
    description: '',
    executor: '',
    paramSchema: '',
    defaultTimeoutSec: 0,
    defaultMaxRetry: 0,
    enabled: true,
  })
  formVisible.value = true
}

const handleEdit = async (selected: any) => {
  if (!canUpdate.value || !dataSource.value.some(row => row.id === selected.id)) return
  pendingCommand = null
  const detail = ++detailGeneration
  const generation = executorGeneration
  let record: any
  try { record = await getTaskType(selected.id) } catch (error: any) {
    if (!disposed && generation === executorGeneration) message.error(error.message || '加载任务类型失败')
    return
  }
  if (disposed || generation !== executorGeneration || detail !== detailGeneration) return
  if (!canUpdate.value) {
    message.warning('当前账户没有调度配置管理权限')
    return
  }
  formTitle.value = '编辑任务类型'
  // Detail uses the PBAC query DTO; keep numeric form fields explicit.
  const num = (v: unknown) => (v !== null && v !== undefined && v !== '' ? Number(v) : 0)
  const numOr = (v: unknown, def: number) => {
    const n = num(v)
    return Number.isNaN(n) ? def : n
  }
  Object.assign(formData, {
    id: record.id ?? undefined,
    revision: record.revision,
    code: record.code ?? '',
    name: record.name ?? '',
    description: record.description ?? '',
    executor: record.executor ?? '',
    paramSchema: record.paramSchema ?? '',
    defaultTimeoutSec: numOr(record.defaultTimeoutSec, 0),
    defaultMaxRetry: numOr(record.defaultMaxRetry, 0),
    enabled: record.enabled !== undefined ? Boolean(record.enabled) : true,
  })
  formVisible.value = true
}

/** 构建创建/更新用 payload，保证数字与空串不导致后端 400 */
function buildTaskTypePayload() {
  const sec = Number(formData.defaultTimeoutSec)
  const retry = Number(formData.defaultMaxRetry)
  return {
    code: String(formData.code ?? '').trim(),
    name: String(formData.name ?? '').trim(),
    description: formData.description ?? '',
    executor: formData.executor ?? '',
    paramSchema: formData.paramSchema.trim() || null,
    defaultTimeoutSec: Number.isNaN(sec) || sec < 0 ? 0 : sec,
    defaultMaxRetry: Number.isNaN(retry) || retry < 0 ? 0 : retry,
    enabled: Boolean(formData.enabled),
  }
}

const handleSubmit = async () => {
  if (saving.value) return
  const generation = executorGeneration
  const code = String(formData.code ?? '').trim()
  const name = String(formData.name ?? '').trim()
  if (!code) {
    message.error('请输入编码')
    return
  }
  if (!name) {
    message.error('请输入名称')
    return
  }
  if (!(formData.id == null ? canCreate.value : canUpdate.value)) {
    message.error('当前账户没有调度配置管理权限')
    return
  }
  try {
    saving.value = true
    const payload = buildTaskTypePayload()
    const token = commandId(JSON.stringify([formData.id,formData.revision,payload]))
    if (formData.id != null) {
      await updateTaskType(formData.id!, {...payload, commandId:token, expectedRevision:formData.revision})
      if (disposed || generation !== executorGeneration) return
      message.success('更新成功')
    } else {
      await createTaskType({...payload, commandId:token})
      if (disposed || generation !== executorGeneration) return
      message.success('创建成功')
    }
    formVisible.value = false
    loadData()
  } catch (error: any) {
    if (!disposed && generation === executorGeneration) message.error(extractErrorFromAxios(error, '操作失败'))
  } finally {
    if (!disposed && generation === executorGeneration) saving.value = false
  }
}

const handleCancel = () => {
  ++detailGeneration
  formVisible.value = false
}

const handleDelete = async (record: any) => {
  const generation = executorGeneration
  if (!canDelete.value || !dataSource.value.some(row => row.id === record.id && row.revision === record.revision)) return
  try {
    await deleteTaskType(record.id, {commandId:commandId(JSON.stringify(['delete',record.id,record.revision])),expectedRevision:record.revision})
    if (disposed || generation !== executorGeneration) return
    message.success('删除成功')
    void loadData()
  } catch (error: any) {
    if (!disposed && generation === executorGeneration) message.error(error.message || '删除失败')
  }
}

watch(() => {
  const user = schedulingHost.getCurrentUser()
  return JSON.stringify([user?.id, user?.userId, user?.activeScopeType, user?.activeScopeId,
    user?.activeTenantId, schedulingHost.getActiveTenantId(), user?.permissionsVersion, [...schedulingHost.getAuthorities()].sort()])
}, () => {
  pendingCommand = null
  saving.value = false
  ++executorGeneration
  ++detailGeneration
  ++dataGeneration
  dataSource.value = []
  pagination.total = 0
  loading.value = false
  selectedRowKeys.value = []
  executorOptions.value = []
  formData.executor = ''
  formVisible.value = false
  void loadExecutors()
  void loadData()
}, { flush: 'sync' })
onBeforeUnmount(() => { disposed = true; ++executorGeneration })
onMounted(async () => {
  await loadExecutors()
  if (disposed) return
  loadData()
})
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: #fff;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
}

.toolbar-container {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 24px;
  border-bottom: 1px solid #f0f0f0;
}

.table-container {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

:deep(.bottom-pagination-table) {
  min-width: 0;
  width: 100%;
}

:deep(.bottom-pagination-table .ant-table-thead > tr > th),
:deep(.bottom-pagination-table .ant-table-tbody > tr > td) {
  white-space: nowrap;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  min-height: 56px;
  padding: 12px 24px;
  border-top: 1px solid #f0f0f0;
  background: #fff;
}

.table-title {
  font-size: 16px;
  font-weight: 500;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.toolbar-btn {
  padding: 0;
}

.action-icon {
  cursor: pointer;
  font-size: 16px;
  color: #666;
  transition: color 0.3s;
}

.action-icon:hover {
  color: #1677ff;
}

.ml-2 {
  margin-left: 8px;
}
</style>
