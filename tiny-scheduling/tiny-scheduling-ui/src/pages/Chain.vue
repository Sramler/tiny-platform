<template>
  <div class="content-container" style="position: relative">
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
        <div class="table-title">任务链管理</div>
        <div class="table-actions">
          <a-button v-if="canCreateChain" type="link" @click="handleCreate" class="toolbar-btn">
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
              <template v-if="column.key === 'cronState'">
                <a-tooltip :title="getCronEffectiveReason(record)">
                  <a-tag
                    v-if="isCronConfigured(record)"
                    :color="isCronEffective(record) ? 'green' : 'red'"
                  >
                    {{ isCronEffective(record) ? 'Cron 生效' : 'Cron 未生效' }}
                  </a-tag>
                  <span v-else style="color: #999">-</span>
                </a-tooltip>
              </template>
              <template v-if="column.key === 'currentVersionId'">
                {{ record.currentVersionNo != null ? `v${record.currentVersionNo}` : '—' }}
              </template>
              <template v-if="column.key === 'publicationStatus'">
                <a-tag v-if="record.publicationStatus" :color="record.publicationStatus === 'PUBLISHED' ? 'green' : 'default'">{{ record.publicationStatus === 'PUBLISHED' ? '已发布' : '未发布' }}</a-tag>
                <span v-else>—</span>
              </template>
              <template v-if="column.key === 'action'">
                <a-space>
                  <a-button type="link" size="small" v-if="canReadChain && canUpdateChain" @click="handleEdit(record)">配置</a-button>
                  <span v-if="canPresentChainEditor" class="chain-editor-action">
                    <a-button type="link" size="small" @click="handleDetail(record)">节点编排</a-button>
                    <span v-if="record.draftVersionNo != null" class="draft-dot" :title="`有草稿 v${record.draftVersionNo}`" :aria-label="`有草稿 v${record.draftVersionNo}`" />
                  </span>
                  <a-button type="link" size="small" @click="handleHistory(record)">运行记录</a-button>
                  <a-tooltip v-if="canOperateSchedulingRun" :title="getTriggerDisabledReason(record)">
                    <span>
                      <a-popconfirm
                        title="确认按配置的执行策略新建或恢复批次？恢复不会重跑成功节点。"
                        ok-text="确认触发"
                        cancel-text="取消"
                        :disabled="!canTriggerChain(record)"
                        @confirm="handleTrigger(record)"
                      >
                        <a-button type="link" size="small" :disabled="!canTriggerChain(record)"
                          >执行一次</a-button
                        >
                      </a-popconfirm>
                    </span>
                  </a-tooltip>
                  <a-popconfirm title="确定要删除吗？" v-if="canDeleteChain" @confirm="handleDelete(record)">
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

    <!-- CHAIN 表单弹窗 -->
    <a-modal
      v-model:open="formVisible"
      :title="formTitle"
      :width="1040"
      :style="{ top: '24px', maxWidth: 'calc(100vw - 32px)' }"
      :body-style="{ maxHeight: 'calc(100dvh - 160px)', overflowY: 'auto' }"
      ok-text="保存"
      cancel-text="取消"
      :confirm-loading="saving"
      @ok="handleSubmit"
      @cancel="handleCancel"
    >
      <a-form class="chain-form" :model="formData" :label-col="{ flex: '120px' }" :wrapper-col="{ flex: 1 }">
        <a-divider class="chain-wide" orientation="left">基础配置</a-divider>
        <a-form-item label="任务链编号">
          <a-input v-model:value="formData.code" placeholder="请输入编码" />
        </a-form-item>
        <a-form-item label="任务链名称" required>
          <a-input v-model:value="formData.name" placeholder="请输入名称" />
        </a-form-item>
        <a-form-item label="执行策略" required>
          <a-select v-model:value="formData.executionStrategy" aria-label="执行策略">
            <a-select-option value="RESUME_TODAY">断点执行（当日）</a-select-option>
            <a-select-option value="RESUME_LATEST">断点执行（每日）</a-select-option>
            <a-select-option value="NEW">新建执行</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="任务链描述">
          <a-input v-model:value="formData.description" placeholder="请输入描述" />
        </a-form-item>
        <a-divider class="chain-wide" orientation="left">调度配置</a-divider>
        <a-form-item label="调度类型">
          <a-select v-model:value="scheduleType" aria-label="任务链调度类型">
            <a-select-option value="NONE">无</a-select-option>
            <a-select-option value="CRON">CRON</a-select-option>
            <a-select-option value="FIX_RATE">固定速度</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="scheduleType === 'CRON'" label="Cron 表达式">
          <a-input-group compact>
            <a-input
              v-model:value="formData.cronExpression"
              placeholder="可选，如 0 0 2 * * ? 表示每日 2 点"
              allow-clear
              style="width: calc(100% - 64px)"
            />
            <a-button type="default" @click="openCronDesigner">设计</a-button>
          </a-input-group>
        </a-form-item>
        <a-form-item v-if="scheduleType === 'FIX_RATE'" label="间隔秒数" required extra="按固定间隔触发，不等待上次批次结束；首次在一个间隔后触发。">
          <a-input-number v-model:value="formData.fixedRateSeconds" :min="1" :max="2147483647" :precision="0" style="width: 100%" aria-label="固定速度秒数" />
        </a-form-item>
        <a-form-item label="调度过期策略">
          <a-select v-model:value="formData.misfireStrategy" aria-label="任务链过期策略">
            <a-select-option value="DO_NOTHING">忽略</a-select-option>
            <a-select-option value="FIRE_ONCE_NOW">立即执行一次</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="执行失败调度策略" extra="只控制未来自动触发，不停止其他运行批次。">
          <a-select v-model:value="formData.failureScheduleStrategy" aria-label="执行失败调度策略">
            <a-select-option value="CONTINUE">继续调度</a-select-option>
            <a-select-option value="STOP">停止调度</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="调度时区">
          <a-select
            v-model:value="formData.cronTimezone"
            placeholder="可选，默认使用系统时区"
            allow-clear
            show-search
            :filter-option="filterTimezoneOption"
          >
            <a-select-option value="Asia/Shanghai">Asia/Shanghai (中国标准时间)</a-select-option>
            <a-select-option value="UTC">UTC (协调世界时)</a-select-option>
            <a-select-option value="America/New_York"
              >America/New_York (美国东部时间)</a-select-option
            >
            <a-select-option value="Europe/London">Europe/London (英国时间)</a-select-option>
            <a-select-option value="Asia/Tokyo">Asia/Tokyo (日本标准时间)</a-select-option>
          </a-select>
        </a-form-item>
        <a-divider class="chain-wide" orientation="left">任务配置</a-divider>
        <a-form-item class="chain-wide" label="链路参数">
          <JsonParameterEditor v-model:value="formData.chainParams" />
        </a-form-item>
        <a-form-item class="chain-wide" label="参数传递策略">
          <a-select v-model:value="formData.parameterStrategy" aria-label="参数传递策略">
            <a-select-option value="MERGE">传递所有节点</a-select-option>
            <a-select-option value="NONE">不传递链路参数（仍传递业务日期）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="批量日期偏移">
          <a-input-number v-model:value="formData.batchDateOffset" :min="-36600" :max="36600" :precision="0" style="width: 100%" aria-label="批量日期偏移" />
        </a-form-item>
        <a-form-item label="启用自动调度"><a-switch v-model:checked="formData.enabled" /></a-form-item>
        <a-form-item v-if="formData.enabled && scheduleType !== 'NONE'" label="自动执行授权截止（本地时间）" required extra="截止后需重新授权，最长 30 天。"><a-input type="datetime-local" v-model:value="formData.executionAuthorityUntil" aria-label="自动执行授权截止" /></a-form-item>
        <div class="chain-wide chain-instructions">
          <strong>说明：</strong>
          <ol>
            <li>执行策略适用于任务链执行一次和定时执行。</li>
            <li>断点执行（当日）：当日内最近一次执行失败或暂停的批次，从断点处继续执行。</li>
            <li>断点执行（每日）：最近一次执行失败或暂停的批次，从断点处继续执行，不限制批次创建日期。</li>
            <li>新建执行：每次执行都会新建批次执行。</li>
            <li>执行失败调度策略：执行失败后可继续或停止后续定时调度，不停止其他运行批次。</li>
          </ol>
        </div>
      </a-form>
    </a-modal>

    <!-- Cron 表达式设计器弹窗 -->
    <a-modal
      v-model:open="cronDesignerVisible"
      title="Cron 表达式设计"
      :width="480"
      @ok="applyCronExpression"
      @cancel="cronDesignerVisible = false"
    >
      <CronDesigner v-model="cronDesignerValue" />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { deadlineInput, deadlineInstant } from '../scheduleConsent'
import { ref, reactive, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import CronDesigner from '../components/CronDesigner.vue'
import JsonParameterEditor from '../components/JsonParameterEditor.vue'
import { message } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { Key } from 'ant-design-vue/es/_util/type'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import {
  chainList,
  getChain,
  createChain,
  updateChain,
  deleteChain,
  triggerChain,
} from '@tiny-platform/scheduling-ui/api'
import { throttle } from '../utils'
import { useSchedulingHost } from '../host'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
} from '../host'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '../host'
import {
  buildPlatformSchedulingQuery,
  buildPlatformSchedulingPath,
  isPlatformRuntimePath,
} from '../host'

const route = useRoute()
const router = useRouter()
const schedulingHost = useSchedulingHost()
const visible = schedulingHost.usePresentation?.(() => schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? '/platform/scheduling' : '/scheduling/chain') ?? (() => false)
const canPresentChainEditor = computed(() => visible('scheduling-chain-editor'))
const scopeAction = (verb: string) => `${schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'platform:' : ''}scheduling:chain:${verb}`
const canReadChain = computed(() => schedulingHost.getAuthorities().includes(scopeAction('read')))
const canCreateChain = computed(() => visible('scheduling-chain-create') && schedulingHost.getAuthorities().includes(scopeAction('create')))
const canUpdateChain = computed(() => visible('scheduling-chain-update') && schedulingHost.getAuthorities().includes(scopeAction('edit')))
const canDeleteChain = computed(() => visible('scheduling-chain-delete') && schedulingHost.getAuthorities().includes(scopeAction('delete')))
const canActivateChain = computed(() => schedulingHost.getAuthorities().includes(scopeAction('activate')))
const commandContext = () => {const user=schedulingHost.getCurrentUser();return JSON.stringify([user?.id,user?.userId,user?.activeScopeType,user?.activeScopeId,user?.activeTenantId,user?.permissionsVersion,schedulingHost.getActiveTenantId(),[...schedulingHost.getAuthorities()].sort(),['create','update','delete','execute','editor'].map(key => visible(`scheduling-chain-${key}`))])}
let listGeneration=0, editorGeneration=0
let writeIntent: {key:string; commandId:string} | null=null
const deleteIntents=new Map<string,string>()
const saving=ref(false)
const canOperateSchedulingRun = computed(() => visible('scheduling-chain-execute') && schedulingHost.getAuthorities().includes(scopeAction('execute')))

const loading = ref(false)
const refreshing = ref(false)
const formVisible = ref(false)
const formTitle = ref('新建任务链')
const selectedRowKeys = ref<string[]>([])
const dataSource = ref<any[]>([])

const query = reactive({
  code: '',
  name: '',
})

const formData = reactive({
  executionStrategy: 'NEW', misfireStrategy: 'DO_NOTHING', failureScheduleStrategy: 'CONTINUE',
  chainParams: '{}', parameterStrategy: 'MERGE', batchDateOffset: 0, executionAuthorityUntil: '',
  id: undefined as string | undefined,
  revision: undefined as string | undefined,
  code: '',
  name: '',
  description: '',
  cronExpression: '' as string,
  fixedRateSeconds: 60,
  cronTimezone: undefined as string | undefined,
  enabled: false,
})

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (total: number) => `共 ${total} 条`,
})

const cronDesignerVisible = ref(false)
const scheduleType = ref('CRON')
const cronDesignerValue = ref('')
function openCronDesigner() {
  cronDesignerValue.value = formData.cronExpression || ''
  cronDesignerVisible.value = true
}
function applyCronExpression() {
  formData.cronExpression = cronDesignerValue.value.trim()
  cronDesignerVisible.value = false
}

const columns: ColumnsType<any> = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 80 },
  { title: '编码', dataIndex: 'code', key: 'code', width: 150 },
  { title: '名称', dataIndex: 'name', key: 'name' },
  { title: '任务链状态', key: 'enabled', width: 100 },
  { title: '自动调度', key: 'cronState', width: 120 },
  { title: '发布状态', key: 'publicationStatus', width: 100 },
  { title: '执行版本', key: 'currentVersionId', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 180 },
  { title: '操作', key: 'action', width: 350, fixed: 'right' as const },
]

const loadData = async () => {
  const generation=++listGeneration, context=commandContext()
  loading.value = true
  try {
    const params = {
      current: pagination.current,
      pageSize: pagination.pageSize,
      ...query,
    }
    const res = await chainList(params)
    if(generation!==listGeneration || context!==commandContext())return
    dataSource.value = res.records
    pagination.total = res.total
  } catch (error: any) {
    if(generation===listGeneration && context===commandContext())message.error(error.message || '加载数据失败')
  } finally {
    if(generation===listGeneration)loading.value = false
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
  selectedRowKeys.value = keys.map(String).filter((k) => /^[1-9][0-9]*$/.test(k))
}

const filterTimezoneOption = (input: string, option: any) => {
  return option.children[0].children.toLowerCase().includes(input.toLowerCase())
}

const handleCreate = () => {
  if (!canCreateChain.value) {
    message.warning('当前账户没有调度配置管理权限')
    return
  }
  ++editorGeneration; writeIntent=null
  formTitle.value = '新建任务链'
  scheduleType.value = 'CRON'
  Object.assign(formData, {
    executionStrategy: 'NEW', misfireStrategy: 'DO_NOTHING', failureScheduleStrategy: 'CONTINUE',
    chainParams: '{}', parameterStrategy: 'MERGE', batchDateOffset: 0, executionAuthorityUntil: '',
    id: undefined,
    revision: undefined,
    code: '',
    name: '',
    description: '',
    cronExpression: '',
    fixedRateSeconds: 60,
    cronTimezone: 'UTC',
    enabled: false,
  })
  formVisible.value = true
}

const handleEdit = async (summary: any) => {
  if(!canReadChain.value || !canUpdateChain.value)return
  const generation=++editorGeneration,context=commandContext();writeIntent=null
  try {
    const record=await getChain(summary.id)
    if(generation!==editorGeneration || context!==commandContext())return
    formTitle.value='编辑任务链'
    scheduleType.value=record.fixedRateSeconds ? 'FIX_RATE' : record.cronExpression ? 'CRON' : 'NONE'
    Object.assign(formData,record,{id:String(record.id),revision:String(record.revision),description:record.description ?? '',cronExpression:record.cronExpression ?? '',fixedRateSeconds:record.fixedRateSeconds ?? 60,cronTimezone:record.cronTimezone || 'UTC',executionAuthorityUntil:deadlineInput(record.executionAuthorityUntil)})
    formVisible.value=true
  }catch(error:any){if(generation===editorGeneration && context===commandContext())message.error(error.message || '加载任务链详情失败')}
}

const handleDetail = (record: any) => {
  if (!canPresentChainEditor.value) return
  router.push({
    path: buildPlatformSchedulingPath(route.path, isPlatformRuntimePath(route.path, 'scheduling') ? '/scheduling/chain' : '/scheduling/chain/detail'),
    query: isPlatformRuntimePath(route.path, 'scheduling')
      ? buildPlatformSchedulingQuery({ ...route.query, id: record.id, editor: '1' })
      : withActiveTenantQuery(
          { id: record.id },
          resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId(),
        ),
  })
}

const handleHistory = (record: any) => {
  router.push({
    path: buildPlatformSchedulingPath(route.path, '/scheduling/chain/history'),
    query: isPlatformRuntimePath(route.path, 'scheduling')
      ? buildPlatformSchedulingQuery({ chainId: record.id })
      : withActiveTenantQuery(
          { chainId: record.id },
          resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId(),
        ),
  })
}

const canTriggerChain = (record: { enabled?: boolean; currentVersionId?: number | null }) => {
  return Boolean(record.enabled && record.currentVersionId)
}

const isCronConfigured = (record: { cronExpression?: string | null; fixedRateSeconds?: number }) => {
  return Boolean(record.fixedRateSeconds || (record.cronExpression && String(record.cronExpression).trim()))
}

const isCronEffective = (record: {
  enabled?: boolean
  cronExpression?: string | null
  currentVersionId?: number | null
}) => {
  if (!Boolean(record.enabled)) return false
  if (!isCronConfigured(record)) return false
  return Boolean(record.currentVersionId)
}

const getCronEffectiveReason = (record: {
  enabled?: boolean
  cronExpression?: string | null
  currentVersionId?: number | null
}) => {
  if (!isCronConfigured(record)) return undefined
  if (record.enabled === false) return '任务链已禁用'
  if (!record.currentVersionId) return '待发布，发布后按配置自动调度'
  return '自动调度已生效（以 ACTIVE 版本执行）'
}

const getTriggerDisabledReason = (record: {
  enabled?: boolean
  currentVersionId?: number | null
}) => {
  if (record.enabled === false) {
    return '任务链已禁用'
  }
  if (!record.currentVersionId) {
    return '请先创建并激活版本'
  }
  return undefined
}

const handleTrigger = async (record: any) => {
  if (!canTriggerChain(record)) {
    message.warning(getTriggerDisabledReason(record) || '当前 CHAIN 不可触发')
    return
  }
  if (!canOperateSchedulingRun.value) {
    message.warning('当前账户没有调度运行操作权限')
    return
  }
  try {
    await triggerChain(record.id)
    message.success('已提交任务链执行，请到运行记录查看批次')
    loadData()
  } catch (error: any) {
    message.error(error.message || '触发失败')
  }
}

const buildChainPayload = () => ({
  executionStrategy: formData.executionStrategy as 'NEW' | 'RESUME_TODAY' | 'RESUME_LATEST',
  misfireStrategy: formData.misfireStrategy as 'DO_NOTHING' | 'FIRE_ONCE_NOW',
  failureScheduleStrategy: formData.failureScheduleStrategy as 'CONTINUE' | 'STOP',
  chainParams: formData.chainParams, parameterStrategy: formData.parameterStrategy as 'MERGE' | 'NONE',
  batchDateOffset: formData.batchDateOffset,
  code: String(formData.code ?? '').trim(),
  name: String(formData.name ?? '').trim(),
  description: formData.description ?? '',
  cronExpression: scheduleType.value === 'CRON' && formData.cronExpression ? String(formData.cronExpression).trim() : null,
  fixedRateSeconds: scheduleType.value === 'FIX_RATE' ? Number(formData.fixedRateSeconds) : null,
  cronTimezone: formData.cronTimezone || 'UTC',
  enabled: Boolean(formData.enabled),
  executionAuthorityUntil: formData.enabled && scheduleType.value !== 'NONE' ? deadlineInstant(formData.executionAuthorityUntil) : null,
})


const handleSubmit = async () => {
  if(saving.value)return
  const generation=editorGeneration,context=commandContext()
  if (scheduleType.value === 'FIX_RATE' && (!Number.isInteger(Number(formData.fixedRateSeconds)) || Number(formData.fixedRateSeconds)<1)) {
    message.error('固定速度请输入正整数秒')
    return
  }
  if (scheduleType.value === 'CRON' && !formData.cronExpression?.trim()) {
    message.error('请配置有效 Cron 表达式')
    return
  }
  if (!formData.code || !formData.name) {
    message.error('请输入名称')
    return
  }
  if (formData.id ? !canUpdateChain.value : !canCreateChain.value) {
    message.error('当前账户没有调度配置管理权限')
    return
  }
  if(formData.enabled && scheduleType.value!=='NONE' && !canActivateChain.value){message.error('当前账户没有自动调度激活权限');return}
  saving.value=true
  try {
    const definition=buildChainPayload(),key=JSON.stringify([context,formData.id,formData.revision,definition])
    if(!writeIntent || writeIntent.key!==key)writeIntent={key,commandId:crypto.randomUUID()}
    const command={commandId:writeIntent.commandId,definition}
    if(formData.id)await updateChain(formData.id,{...command,expectedRevision:String(formData.revision)})
    else await createChain(command)
    if(generation!==editorGeneration || context!==commandContext())return
    writeIntent=null;message.success(formData.id?'更新成功':'创建成功');formVisible.value=false;void loadData()
  }catch(error:any){if(generation===editorGeneration && context===commandContext())message.error(error.message || '操作失败')}
  finally{saving.value=false}
}

const handleCancel = () => {
  ++editorGeneration;writeIntent=null
  formVisible.value = false
}

const handleDelete = async (record:any) => {
  if(!canDeleteChain.value)return
  const context=commandContext(),id=String(record.id),revision=String(record.revision),key=`${id}:${revision}`
  if(!deleteIntents.has(key))deleteIntents.set(key,crypto.randomUUID())
  try{
    await deleteChain(id,{commandId:deleteIntents.get(key)!,expectedRevision:revision})
    if(context!==commandContext())return
    deleteIntents.delete(key);message.success('删除成功');void loadData()
  }catch(error:any){if(context===commandContext())message.error(error.message || '删除失败')}
}
function clearChainContext(){++listGeneration;++editorGeneration;dataSource.value=[];pagination.total=0;selectedRowKeys.value=[];formVisible.value=false;writeIntent=null;deleteIntents.clear()}
watch(commandContext,()=>{clearChainContext();void loadData()},{flush:'sync'})

function handleActiveScopeChanged() {
  clearChainContext();void loadData()
}

// The platform workspace keeps the list mounted while editing. Refresh its
// publication and draft projection when returning, without resetting filters.
watch(() => route.query.editor, (current, previous) => {
  if (previous === '1' && current !== '1') void loadData()
})

onMounted(() => {
  loadData()
  window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})

onBeforeUnmount(() => {
  window.removeEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})
</script>

<style scoped>
.chain-editor-action{display:inline-flex;align-items:center;gap:5px;white-space:nowrap}
.chain-editor-action :deep(.ant-btn){padding-right:0}
.draft-dot{display:inline-block;width:7px;height:7px;flex-shrink:0;border-radius:50%;background:#d48806;cursor:help}
.chain-form { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 24px; }
.chain-wide { grid-column: 1 / -1; }
@media (max-width: 760px) { .chain-form { grid-template-columns: 1fr; } }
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

.chain-instructions { display: flex; gap: 8px; line-height: 1.8; }
.chain-instructions > strong { color: #cf1322; flex-shrink: 0; }
.chain-instructions ol { margin: 0; padding-left: 22px; }
</style>
