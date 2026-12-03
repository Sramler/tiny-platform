<template>
  <div class="content-container">
    <div v-if="!canView" class="content-card">
      <div class="platform-guard-card">
        <div class="platform-guard-kicker">Permission Required</div>
        <h3>授权审计日志需要额外授权</h3>
        <p>
          当前页面属于后台配置面。只有具备 <code>system:audit:auth:view</code> 或管理员权限的用户，才能查看授权审计日志。
        </p>
      </div>
    </div>
    <div v-else class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item v-if="isPlatformScope" label="租户ID">
            <a-input v-model:value="query.tenantId" placeholder="请输入租户ID" style="width: 140px" />
          </a-form-item>
          <a-form-item label="事件类型">
            <a-select
              v-model:value="query.eventType"
              placeholder="全部"
              style="width: 180px"
              allow-clear
              :options="eventTypeOptions"
            />
          </a-form-item>
          <a-form-item label="目标用户ID">
            <a-input v-model:value="query.targetUserId" placeholder="请输入用户ID" style="width: 160px" />
          </a-form-item>
          <a-form-item label="操作用户ID">
            <a-input v-model:value="query.actorUserId" placeholder="请输入操作用户ID" style="width: 160px" />
          </a-form-item>
          <a-form-item label="结果">
            <a-select
              v-model:value="query.result"
              placeholder="全部"
              style="width: 140px"
              allow-clear
              :options="resultOptions"
            />
          </a-form-item>
          <a-form-item label="权限码">
            <a-input v-model:value="query.resourcePermission" placeholder="请输入权限码" style="width: 220px" />
          </a-form-item>
          <a-form-item label="原因">
            <a-input v-model:value="query.detailReason" placeholder="请输入审计原因" style="width: 200px" />
          </a-form-item>
          <a-form-item label="载体类型">
            <a-select
              v-model:value="query.carrierType"
              placeholder="全部"
              style="width: 160px"
              allow-clear
              :options="carrierTypeOptions"
            />
          </a-form-item>
          <a-form-item label="requirementGroup">
            <a-input-number
              v-model:value="query.requirementGroup"
              placeholder="如 0"
              :min="0"
              style="width: 140px"
            />
          </a-form-item>
          <a-form-item label="决策(decision)">
            <a-select
              v-model:value="query.decision"
              placeholder="全部"
              style="width: 140px"
              allow-clear
              :options="decisionOptions"
            />
          </a-form-item>
          <a-form-item label="时间范围">
            <a-range-picker v-model:value="query.dateRange" show-time />
          </a-form-item>
          <a-form-item v-if="isPlatformScope && canExport" label="导出理由">
            <a-input v-model:value="exportContext.reason" placeholder="用于高敏感治理导出" style="width: 220px" />
          </a-form-item>
          <a-form-item v-if="isPlatformScope && canExport" label="工单号">
            <a-input v-model:value="exportContext.ticketId" placeholder="可选，用于审计追踪" style="width: 180px" />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="handleSearch">搜索</a-button>
            <a-button class="ml-2" @click="handleReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>
      <div class="toolbar-container">
        <div class="table-title">授权审计日志</div>
        <div class="table-actions">
          <a-button v-if="canExport" type="link" @click="handleExport" :loading="exporting">
            导出 CSV
          </a-button>
          <a-button v-if="canPurge" type="link" danger @click="openPurgeModal">
            <template #icon><DeleteOutlined /></template>
            清理日志
          </a-button>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="reloadAll">
              <ReloadOutlined :spin="loading" />
            </span>
          </a-tooltip>
        </div>
      </div>
      <div class="summary-container">
        <div class="summary-grid">
          <div v-for="metric in summaryMetrics" :key="metric.key" class="summary-card">
            <div class="summary-label">{{ metric.label }}</div>
            <div class="summary-value" :class="metric.tone">{{ summary[metric.key] }}</div>
          </div>
        </div>
        <div class="summary-note">按审计记录统计，同一次操作可能产生多条记录。</div>
        <div v-if="summary.eventTypeCounts.length" class="summary-tags">
          <span class="summary-tags-label">高频事件</span>
          <span
            v-for="item in summary.eventTypeCounts.slice(0, 5)"
            :key="`${item.eventType}-${item.count}`"
            class="summary-tag"
          >
            {{ item.eventType }} · {{ item.count }}
          </span>
        </div>
      </div>
      <div class="table-container">
        <div class="table-scroll-area">
          <a-table
            :columns="columns"
            :data-source="tableData"
            :pagination="false"
            :row-key="(record: any) => String(record.id)"
            bordered
            :loading="loading"
            :scroll="{ x: 'max-content' }"
            :expandedRowKeys="expandedRowKeys"
            @expandedRowsChange="(keys: Key[]) => (expandedRowKeys = keys)"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'eventType'">
                <a-tag>{{ record.eventType }}</a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'result'">
                <a-tag :color="resultColor(record.result)">
                  {{ record.result }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'createdAt'">
                {{ formatDateTime(record.createdAt) }}
              </template>
            </template>
            <template #expandedRowRender="{ record }">
              <div class="expanded-detail">
                <p><strong>事件详情：</strong></p>
                <pre class="detail-json">{{ formatJson(record.eventDetail) }}</pre>
                <p v-if="record.resultReason"><strong>结果原因：</strong>{{ record.resultReason }}</p>
              </div>
            </template>
          </a-table>
        </div>
        <div class="pagination-container">
          <a-pagination
            v-model:current="pagination.current"
            :page-size="pagination.pageSize"
            :total="pagination.total"
            show-size-changer
            :page-size-options="['10', '20', '50']"
            :show-total="(total: number) => `共 ${total} 条`"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
          />
        </div>
      </div>
    </div>

    <a-modal
      v-model:open="purgeModalVisible"
      title="清理审计日志"
      @ok="handlePurge"
      @cancel="purgeModalVisible = false"
      :confirm-loading="purging"
    >
      <p>仅清理当前管理作用域内、指定保留天数之前的授权审计日志。平台作用域只清理平台日志，不包含租户日志。此操作不可恢复。</p>
      <a-form layout="vertical">
        <a-form-item label="保留天数" required>
          <a-input-number v-model:value="retentionDays" :min="1" :max="3650" style="width: 200px" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, watch, onBeforeUnmount } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { message } from 'ant-design-vue'
import { ReloadOutlined, DeleteOutlined } from '@ant-design/icons-vue'
import { isPlatformPrincipal } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { AUTHORIZATION_AUDIT_EVENT_OPTIONS } from '@tiny-platform/ui-infrastructure/constants/audit'
import {
  exportAuthorizationAuditLogs,
  getAuthorizationAuditSummary,
  listAuditLogs,
  purgeAuditLogs,
} from '@tiny-platform/audit-ui/api/audit'
import type { AuditLog, AuthorizationAuditQueryParams, AuthorizationAuditSummary } from '@tiny-platform/audit-ui/api/audit'
import type { Dayjs } from 'dayjs'
import type { Key } from 'ant-design-vue/es/_util/type'

const { user } = useAuth()
const canView = computed(() => !!user.value)
const props = withDefaults(defineProps<{ pagePath?: string }>(), { pagePath: '/system/audit/authorization' })
const presentation = useUiActionProjection(computed(() => props.pagePath), canView)
const canExport = computed(() => canView.value && presentation.visible('audit-authorization-export'))
const canPurge = computed(() => canView.value && presentation.visible('audit-authorization-purge'))
const authorizationContext = computed(() => JSON.stringify([user.value?.id,user.value?.userId,user.value?.activeScopeType,user.value?.activeTenantId,user.value?.activeScopeId,user.value?.permissionsVersion]))
let purgeGeneration = 0
const isPlatformScope = computed(() => isPlatformPrincipal(user.value))
const auditDomain = computed(() => isPlatformScope.value ? 'platform' as const : 'tenant' as const)
let listGeneration = 0, summaryGeneration = 0, exportGeneration = 0
const eventTypeOptions = AUTHORIZATION_AUDIT_EVENT_OPTIONS
const resultOptions = [
  { label: 'ALLOW', value: 'ALLOW' },
  { label: 'DENY', value: 'DENY' },
  { label: 'NOT_APPLICABLE', value: 'NOT_APPLICABLE' },
  { label: 'SUCCESS', value: 'SUCCESS' },
  { label: 'DENIED', value: 'DENIED' },
]
function resultColor(result?: string) {
  if (result === 'ALLOW' || result === 'SUCCESS') return 'green'
  if (result === 'DENY' || result === 'DENIED') return 'red'
  return undefined
}
const carrierTypeOptions = [
  { label: 'menu', value: 'menu' },
  { label: 'ui_action', value: 'ui_action' },
  { label: 'api_endpoint', value: 'api_endpoint' },
]
const decisionOptions = [
  { label: 'ALLOW', value: 'ALLOW' },
  { label: 'DENY', value: 'DENY' },
]

const query = ref<{
  tenantId: string
  eventType: string | undefined
  targetUserId: string
  actorUserId: string
  result: string | undefined
  resourcePermission: string
  detailReason: string
  carrierType: string | undefined
  requirementGroup: number | undefined
  decision: string | undefined
  dateRange: [Dayjs, Dayjs] | undefined
}>({
  tenantId: '',
  eventType: undefined,
  targetUserId: '',
  actorUserId: '',
  result: undefined,
  resourcePermission: '',
  detailReason: '',
  carrierType: undefined,
  requirementGroup: undefined,
  decision: undefined,
  dateRange: undefined,
})
const exportContext = ref({
  reason: '',
  ticketId: '',
})

const tableData = ref<AuditLog[]>([])
const summaryMetrics = [
  { key: 'totalCount', label: '审计记录总数', tone: '' },
  { key: 'decisionAllowCount', label: '最终决策允许', tone: 'success' },
  { key: 'decisionDenyCount', label: '最终决策拒绝', tone: 'danger' },
  { key: 'sourceRejectedCount', label: '来源校验拒绝', tone: 'danger' },
  { key: 'mutationSuccessCount', label: '业务提交成功', tone: 'success' },
  { key: 'otherCount', label: '其他记录', tone: '' },
] as const
const summary = ref<AuthorizationAuditSummary>({
  totalCount: 0,
  decisionAllowCount: 0,
  decisionDenyCount: 0,
  sourceRejectedCount: 0,
  mutationSuccessCount: 0,
  otherCount: 0,
  eventTypeCounts: [],
})
const loading = ref(false)
const expandedRowKeys = ref<Key[]>([])
const pagination = ref({ current: 1, pageSize: 10, total: 0 })

const columns = [
  { title: 'ID', dataIndex: 'id', width: 80 },
  { title: '事件类型', dataIndex: 'eventType', width: 180 },
  { title: '操作用户', dataIndex: 'actorUserId', width: 100 },
  { title: '目标用户', dataIndex: 'targetUserId', width: 100 },
  { title: '角色ID', dataIndex: 'roleId', width: 80 },
  { title: '模块', dataIndex: 'module', width: 120 },
  { title: '权限', dataIndex: 'resourcePermission', width: 180 },
  { title: '结果', dataIndex: 'result', width: 100 },
  { title: 'IP地址', dataIndex: 'ipAddress', width: 140 },
  { title: '时间', dataIndex: 'createdAt', width: 180 },
]

const purgeModalVisible = ref(false)
const retentionDays = ref(90)
const purging = ref(false)
const exporting = ref(false)

function buildQueryParams(includePaging = false): AuthorizationAuditQueryParams {
  const params: AuthorizationAuditQueryParams = {}
  if (includePaging) {
    params.page = pagination.value.current - 1
    params.size = pagination.value.pageSize
  }
  if (isPlatformScope.value && query.value.tenantId) params.tenantId = query.value.tenantId
  if (query.value.eventType) params.eventType = query.value.eventType
  if (query.value.targetUserId) params.targetUserId = query.value.targetUserId
  if (query.value.actorUserId) params.actorUserId = query.value.actorUserId
  if (query.value.result) params.result = query.value.result
  if (query.value.resourcePermission) params.resourcePermission = query.value.resourcePermission
  if (query.value.detailReason) params.detailReason = query.value.detailReason
  if (query.value.carrierType) params.carrierType = query.value.carrierType
  if (query.value.requirementGroup !== undefined) {
    const value = Number(query.value.requirementGroup)
    if (!Number.isNaN(value)) params.requirementGroup = value
  }
  if (query.value.decision) params.decision = query.value.decision
  if (query.value.dateRange && query.value.dateRange[0]) {
    params.startTime = query.value.dateRange[0].toISOString()
    params.endTime = query.value.dateRange[1].toISOString()
  }
  return params
}

function buildExportParams(): AuthorizationAuditQueryParams {
  const params = buildQueryParams(false)
  if (exportContext.value.reason) params.reason = exportContext.value.reason
  if (exportContext.value.ticketId) params.ticketId = exportContext.value.ticketId
  return params
}

async function loadData() {
  if (!canView.value) return
  const current = ++listGeneration
  loading.value = true
  try {
    const res = await listAuditLogs(buildQueryParams(true), auditDomain.value)
    if (current !== listGeneration) return
    tableData.value = Array.isArray(res.content) ? res.content : []
    pagination.value.total = Number(res.totalElements) || 0
  } catch {
    if (current !== listGeneration) return
    tableData.value = []
    pagination.value.total = 0
  } finally {
    if (current === listGeneration) loading.value = false
  }
}

async function loadSummary() {
  if (!canView.value) return
  const current = ++summaryGeneration
  try {
    const res = await getAuthorizationAuditSummary(buildQueryParams(false), auditDomain.value)
    if (current !== summaryGeneration) return
    summary.value = {
      totalCount: Number(res.totalCount) || 0,
      decisionAllowCount: Number(res.decisionAllowCount) || 0,
      decisionDenyCount: Number(res.decisionDenyCount) || 0,
      sourceRejectedCount: Number(res.sourceRejectedCount) || 0,
      mutationSuccessCount: Number(res.mutationSuccessCount) || 0,
      otherCount: Number(res.otherCount) || 0,
      eventTypeCounts: Array.isArray(res.eventTypeCounts) ? res.eventTypeCounts : [],
    }
  } catch {
    if (current !== summaryGeneration) return
    summary.value = {
      totalCount: 0,
      decisionAllowCount: 0,
      decisionDenyCount: 0,
      sourceRejectedCount: 0,
      mutationSuccessCount: 0,
      otherCount: 0,
      eventTypeCounts: [],
    }
  }
}

async function reloadAll() {
  await Promise.all([loadData(), loadSummary()])
}

function buildCsvDownloadName(prefix: string) {
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${prefix}_${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}_${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}.csv`
}

async function handleExport() {
  if (!canExport.value || exporting.value) return
  const current = ++exportGeneration
  exporting.value = true
  try {
    const blob = await exportAuthorizationAuditLogs(buildExportParams(), auditDomain.value)
    if (current !== exportGeneration) return
    const url = window.URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = buildCsvDownloadName('authorization_audit')
    anchor.click()
    window.URL.revokeObjectURL(url)
    message.success('导出成功，文件已开始下载')
  } catch (error: any) {
    if (current === exportGeneration) message.error('导出失败: ' + (error?.message || '未知错误'))
  } finally {
    if (current === exportGeneration) exporting.value = false
  }
}

function handleSearch() {
  pagination.value.current = 1
  reloadAll()
}

function handleReset() {
  query.value = {
    tenantId: '',
    eventType: undefined,
    targetUserId: '',
    actorUserId: '',
    result: undefined,
    resourcePermission: '',
    detailReason: '',
    carrierType: undefined,
    requirementGroup: undefined,
    decision: undefined,
    dateRange: undefined,
  }
  exportContext.value = {
    reason: '',
    ticketId: '',
  }
  pagination.value.current = 1
  reloadAll()
}

function handlePageChange(page: number) {
  pagination.value.current = page
  loadData()
}

function handlePageSizeChange(_current: number, size: number) {
  pagination.value.pageSize = size
  pagination.value.current = 1
  loadData()
}

function openPurgeModal() {
  if (!canPurge.value) return
  purgeGeneration++
  retentionDays.value = 90
  purgeModalVisible.value = true
}

async function handlePurge() {
  if (!Number.isInteger(retentionDays.value) || retentionDays.value < 1 || retentionDays.value > 3650) {
    message.warning('请输入有效的保留天数')
    return
  }
  if (!canPurge.value || !purgeModalVisible.value || purging.value) return
  const current = purgeGeneration
  const days = retentionDays.value
  purging.value = true
  try {
    await purgeAuditLogs(days, auditDomain.value)
    if (current !== purgeGeneration) return
    message.success(`已清理当前作用域 ${days} 天前的授权审计日志`)
    purgeModalVisible.value = false
    reloadAll()
  } catch (error: any) {
    if (current === purgeGeneration) message.error('清理失败: ' + (error.message || '未知错误'))
  } finally {
    if (current === purgeGeneration) purging.value = false
  }
}

watch(canExport, allowed => {
  if (!allowed) { ++exportGeneration; exporting.value = false }
}, { flush: 'sync' })
watch(canPurge, allowed => {
  if (!allowed) { ++purgeGeneration; purgeModalVisible.value = false; purging.value = false }
}, { flush: 'sync' })
watch(authorizationContext, () => {
  purgeGeneration++; listGeneration++; summaryGeneration++; exportGeneration++
  purgeModalVisible.value = false; purging.value = false; loading.value = false; exporting.value = false
  tableData.value = []; expandedRowKeys.value = []; pagination.value.total = 0; pagination.value.current = 1
  summary.value = { totalCount: 0, decisionAllowCount: 0, decisionDenyCount: 0, sourceRejectedCount: 0, mutationSuccessCount: 0, otherCount: 0, eventTypeCounts: [] }
  if (canView.value) void reloadAll()
}, { flush: 'sync' })
onBeforeUnmount(() => { purgeGeneration++; listGeneration++; summaryGeneration++; exportGeneration++ })

function formatDateTime(dateTime: string | null | undefined): string {
  if (!dateTime) return '-'
  try {
    return new Date(dateTime).toLocaleString('zh-CN', {
      year: 'numeric', month: '2-digit', day: '2-digit',
      hour: '2-digit', minute: '2-digit', second: '2-digit',
    })
  } catch {
    return '-'
  }
}

function formatJson(value: string | null | undefined): string {
  if (!value) return '-'
  try {
    return JSON.stringify(JSON.parse(value), null, 2)
  } catch {
    return value
  }
}

onMounted(() => {
  if (canView.value) reloadAll()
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
}
.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
}
.toolbar-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #f0f0f0;
  padding: 8px 24px;
}
.summary-container {
  padding: 16px 24px;
  border-bottom: 1px solid #f0f0f0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.summary-card {
  border: 1px solid #f0f0f0;
  border-radius: 12px;
  padding: 16px;
  background: linear-gradient(180deg, #ffffff 0%, #fafafa 100%);
}
.summary-label {
  color: var(--color-text-secondary, #595959);
  font-size: 13px;
}
.summary-value {
  margin-top: 8px;
  font-size: 28px;
  line-height: 1;
  font-weight: 700;
  color: #1f1f1f;
}
.summary-value.success {
  color: #237804;
}
.summary-value.danger {
  color: #cf1322;
}
.summary-note {
  margin-top: 10px;
  color: var(--color-text-secondary, #595959);
  font-size: 12px;
}
.summary-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}
.summary-tags-label {
  color: var(--color-text-secondary, #595959);
  font-size: 13px;
}
.summary-tag {
  border-radius: 999px;
  background: #f5f5f5;
  padding: 4px 10px;
  font-size: 12px;
  color: #434343;
}
.table-title {
  font-size: 16px;
  font-weight: bold;
  color: #222;
}
.table-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}
.table-container {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.table-scroll-area {
  flex: 1;
  min-height: 0;
  overflow: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
}
.table-scroll-area::-webkit-scrollbar {
  display: none;
}
.pagination-container {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 12px 24px;
  min-height: 56px;
}
.action-icon {
  font-size: 18px;
  cursor: pointer;
  color: #595959;
  border-radius: 4px;
  padding: 8px;
  transition: color 0.2s, background 0.2s;
  display: flex;
  align-items: center;
  justify-content: center;
}
.action-icon:hover {
  color: #1890ff;
  background: #f5f5f5;
}
.ml-2 {
  margin-left: 8px;
}
.expanded-detail {
  padding: 12px 24px;
}
.detail-json {
  background: #f5f5f5;
  padding: 12px;
  border-radius: 4px;
  font-size: 13px;
  max-height: 300px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
@media (max-width: 960px) {
  .summary-grid {
    grid-template-columns: 1fr;
  }
}
</style>
