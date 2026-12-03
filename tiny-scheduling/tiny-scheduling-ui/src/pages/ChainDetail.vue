<template>
  <div class="chain-detail-container" :class="{'chain-workspace':workspace}">
    <a-button v-if="workspace" class="workspace-close" aria-label="关闭节点编排" title="返回列表" @click="handleBack">×</a-button>
    <a-page-header
      v-if="!workspace"
      :title="chainInfo.name || 'CHAIN详情'"
      :sub-title="chainInfo.description"
      @back="handleBack"
    >
      <template #extra>
        <a-space>
          <a-tooltip title="查看并操作单次运行记录">
            <a-button @click="handleHistory">任务链运行历史</a-button>
          </a-tooltip>
          <a-tooltip :title="triggerDisabledReason">
            <span>
              <a-popconfirm
                title="确认使用当前已发布版本创建一次运行？"
                ok-text="确认触发"
                cancel-text="取消"
                :disabled="!canTriggerChain || !canOperateSchedulingRun"
                @confirm="handleTrigger"
              >
                <a-button
                  :loading="triggering"
                  :disabled="!canTriggerChain || !canOperateSchedulingRun"
                >
                  触发执行
                </a-button>
              </a-popconfirm>
            </span>
          </a-tooltip>
          <a-popconfirm
            v-if="chainInfo.enabled"
            :key="rootContext() + ':disable'"
            title="确认禁用该 CHAIN 并暂停后续定时调度吗？"
            ok-text="确认暂停"
            cancel-text="取消"
            :disabled="!canUpdateChain"
            @confirm="handlePause"
          >
            <a-button :disabled="!canUpdateChain">暂停 CHAIN</a-button>
          </a-popconfirm>
          <a-popconfirm
            v-else
            :key="rootContext() + ':enable'"
            ok-text="确认恢复"
            cancel-text="取消"
            :disabled="!canUpdateChain"
            @confirm="handleResume"
          >
            <template #title><div>确认恢复后续自动调度？</div><a-input type="datetime-local" v-model:value="activationDeadline" aria-label="自动执行授权截止" /><div>请明确选择授权截止时间，最长 30 天。</div></template>
            <a-button :disabled="!canUpdateChain">恢复 CHAIN</a-button>
          </a-popconfirm>
          <a-button :disabled="!canUpdateChain" @click="handleEdit">编辑</a-button>
        </a-space>
      </template>
    </a-page-header>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="graph" tab="任务链编排">
        <ChainEditor v-if="chainId" :chain-id="chainId" @saved="loadChain()" />
      </a-tab-pane>
      <!-- 基本信息 -->
      <a-tab-pane key="info" tab="基本信息">
        <a-card class="info-card">
          <a-descriptions :column="2" bordered>
            <a-descriptions-item label="CHAIN ID">{{ chainInfo.id }}</a-descriptions-item>
            <a-descriptions-item label="编码">{{ chainInfo.code || '-' }}</a-descriptions-item>
            <a-descriptions-item label="名称">{{ chainInfo.name }}</a-descriptions-item>
            <a-descriptions-item label="状态">
              <a-tag :color="chainInfo.enabled ? 'green' : 'red'">
                {{ chainInfo.enabled ? '启用' : '禁用' }}
              </a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="描述" :span="2">{{
              chainInfo.description || '-'
            }}</a-descriptions-item>
            <a-descriptions-item label="Cron 表达式">{{
              chainInfo.cronExpression || '-'
            }}</a-descriptions-item>
            <a-descriptions-item label="Cron 时区">{{
              chainInfo.cronTimezone || '系统默认'
            }}</a-descriptions-item>
            <a-descriptions-item label="Cron 生效">
              <a-tooltip :title="getCronEffectiveReason(chainInfo)">
                <a-tag
                  v-if="isCronConfigured(chainInfo)"
                  :color="isCronEffective(chainInfo) ? 'green' : 'red'"
                >
                  {{ isCronEffective(chainInfo) ? '生效' : '未生效' }}
                </a-tag>
                <span v-else style="color: #999">-</span>
              </a-tooltip>
            </a-descriptions-item>
            <a-descriptions-item label="当前版本ID">{{
              chainInfo.currentVersionId || '-'
            }}</a-descriptions-item>
            <a-descriptions-item label="创建时间">{{ chainInfo.createdAt }}</a-descriptions-item>
          </a-descriptions>
        </a-card>
      </a-tab-pane>

      <!-- 版本管理 -->

      <!-- 节点管理 -->

      <!-- 依赖关系 -->
    </a-tabs>

    <!-- CHAIN 编辑弹窗 -->
    <a-modal
      v-model:open="chainFormVisible"
      title="编辑 CHAIN"
      :width="700"
      @ok="handleSubmitChain"
      @cancel="handleCancelChain"
    >
      <a-form :model="chainFormData" :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="编码">
          <a-input v-model:value="chainFormData.code" placeholder="请输入编码" />
        </a-form-item>
        <a-form-item label="名称" required>
          <a-input v-model:value="chainFormData.name" placeholder="请输入名称" />
        </a-form-item>
        <a-form-item label="描述">
          <a-textarea v-model:value="chainFormData.description" :rows="3" placeholder="请输入描述" />
        </a-form-item>
        <a-form-item label="Cron 表达式">
          <a-input-group compact>
            <a-input
              v-model:value="chainFormData.cronExpression"
              placeholder="可选，如 0 0 2 * * ? 表示每日 2 点"
              allow-clear
              style="width: calc(100% - 64px)"
            />
            <a-button type="default" @click="openCronDesigner">设计</a-button>
          </a-input-group>
        </a-form-item>
        <a-form-item label="Cron 时区">
          <a-select
            v-model:value="chainFormData.cronTimezone"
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
        <a-form-item v-if="chainFormData.enabled && (chainFormData.cronExpression || chainFormData.fixedRateSeconds)" label="自动执行授权截止（本地时间）" required extra="截止后需重新授权，最长 30 天。"><a-input type="datetime-local" v-model:value="chainFormData.executionAuthorityUntil" aria-label="自动执行授权截止" /></a-form-item>
        <a-form-item label="启用自动调度">
          <a-switch v-model:checked="chainFormData.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 版本表单弹窗 -->

    <!-- 节点表单弹窗 -->

    <!-- 边表单弹窗 -->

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
import { ref, reactive, onMounted, computed, watch } from 'vue'
import CronDesigner from '../components/CronDesigner.vue'
import ChainEditor from '../components/ChainEditor.vue'
defineProps<{workspace?:boolean}>()
import { message } from 'ant-design-vue'
import { useRouter, useRoute } from 'vue-router'
import { useSchedulingHost } from '../host'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
} from '../host'
import {
  buildPlatformSchedulingQuery,
  buildPlatformSchedulingPath,
  isPlatformRuntimePath,
} from '../host'
import {
  getChain,
  updateChain,
  triggerChain,


} from '@tiny-platform/scheduling-ui/api'

const router = useRouter()
const route = useRoute()
const schedulingHost = useSchedulingHost()

const canOperateSchedulingRun = computed(() => schedulingHost.getAuthorities().includes(`${schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'platform:' : ''}scheduling:chain:execute`))

const rootAction = (verb: string) => schedulingHost.getAuthorities().includes(`${schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'platform:' : ''}scheduling:chain:${verb}`)
const canUpdateChain = computed(() => rootAction('read') && rootAction('edit'))
const rootContext = () => JSON.stringify([schedulingHost.getCurrentUser(), [...schedulingHost.getAuthorities()].sort()])
let rootGeneration = 0
let rootWriteIntent: {key:string; commandId:string} | null = null
let rootSaving = false
const rootId = computed(() => String(route.query.id ?? route.query.chainId ?? ''))
// 支持 query.id 或 query.chainId（与 CHAIN 列表跳转及菜单链接保持一致）
const chainId = rootId
const canEditVersion = computed(() => schedulingHost.getAuthorities().includes(`${schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'platform:' : ''}scheduling:chain-version:edit`))
const activeTab = ref('graph')
const triggering = ref(false)
const activationDeadline = ref('')
const chainInfo = ref<any>({})
const chainFormVisible = ref(false)
const chainFormData = reactive({
  id: undefined as string | undefined,
  revision: '',
  code: '',
  name: '',
  description: '',
  cronExpression: '' as string,
  cronTimezone: undefined as string | undefined,
  enabled: true,
  fixedRateSeconds: null as number | null,
  executionStrategy: 'NEW' as 'NEW' | 'RESUME_TODAY' | 'RESUME_LATEST',
  misfireStrategy: 'DO_NOTHING' as 'DO_NOTHING' | 'FIRE_ONCE_NOW',
  failureScheduleStrategy: 'CONTINUE' as 'CONTINUE' | 'STOP',
  chainParams: '{}',
  parameterStrategy: 'MERGE' as 'MERGE' | 'NONE',
  batchDateOffset: 0,
  executionAuthorityUntil: '',
})

const isCronConfigured = (record: { cronExpression?: string | null }) => {
  return Boolean(record.cronExpression && String(record.cronExpression).trim())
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
  if (record.enabled === false) return 'CHAIN 已禁用'
  if (!record.currentVersionId) return '无 ACTIVE 版本，Cron 不会生效'
  return 'Cron 已生效（以 ACTIVE 版本执行）'
}

const cronDesignerVisible = ref(false)
const cronDesignerValue = ref('')
function openCronDesigner() {
  cronDesignerValue.value = chainFormData.cronExpression || ''
  cronDesignerVisible.value = true
}
function applyCronExpression() {
  chainFormData.cronExpression = cronDesignerValue.value.trim()
  cronDesignerVisible.value = false
}

const canTriggerChain = computed(() =>
  Boolean(chainInfo.value.currentVersionId),
)

const triggerDisabledReason = computed(() => {
  if (!chainInfo.value.currentVersionId) {
    return '请先创建并激活版本'
  }
  return undefined
})

const loadChain = async () => {
  try {
    const generation = ++rootGeneration
    const context = rootContext()
    const detail = await getChain(rootId.value)
    if (generation !== rootGeneration || context !== rootContext()) return
    chainInfo.value = detail
  } catch (error: any) {
    message.error(error.message || '加载CHAIN信息失败')
  }
}

const handleBack = () => {
  if(route.query.editor === '1') {
    const query={...route.query};delete query.editor;delete query.id
    router.push({path:route.path,query})
  }else router.back()
}

const handleHistory = () => {
  router.push({
    path: buildPlatformSchedulingPath(route.path, '/scheduling/chain/history'),
    query: isPlatformRuntimePath(route.path, 'scheduling')
      ? buildPlatformSchedulingQuery({ chainId: String(chainId.value) })
      : withActiveTenantQuery(
          { chainId: String(chainId.value) },
          resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId(),
        ),
  })
}

const filterTimezoneOption = (input: string, option: any) => {
  return option.children[0].children.toLowerCase().includes(input.toLowerCase())
}

const handleEdit = async () => {
  if (!canUpdateChain.value) return
  try {
    const context = rootContext(), generation = ++rootGeneration
    const detail = await getChain(rootId.value)
    if (generation !== rootGeneration || context !== rootContext()) return
    chainInfo.value = detail
    Object.assign(chainFormData, detail, {cronExpression:detail.cronExpression ?? '',cronTimezone:detail.cronTimezone,executionAuthorityUntil:deadlineInput(detail.executionAuthorityUntil)})
    rootWriteIntent = null
    chainFormVisible.value = true
  } catch (error:any) { message.error(error.message || '加载受控详情失败') }
}

const handleSubmitChain = async () => {
  if (rootSaving || !canUpdateChain.value) return
  const context = rootContext()
  const {id,revision,code,name,description,enabled,cronExpression,cronTimezone,fixedRateSeconds,executionStrategy,misfireStrategy,failureScheduleStrategy,chainParams,parameterStrategy,batchDateOffset,executionAuthorityUntil} = chainFormData
  if (!id || !revision || !cronTimezone) return
  const definition = {code,name,description,enabled,cronExpression:cronExpression || null,cronTimezone,fixedRateSeconds,executionStrategy,misfireStrategy,failureScheduleStrategy,chainParams,parameterStrategy,batchDateOffset,executionAuthorityUntil:enabled && (cronExpression || fixedRateSeconds) ? deadlineInstant(executionAuthorityUntil) : null}
  if (enabled && (definition.cronExpression || fixedRateSeconds) && !rootAction('activate')) {message.warning('缺少独立激活权限');return}
  const key = JSON.stringify([context,id,revision,definition])
  if (rootWriteIntent?.key !== key) rootWriteIntent = {key,commandId:crypto.randomUUID()}
  rootSaving = true
  try {
    await updateChain(id, {commandId:rootWriteIntent.commandId,expectedRevision:revision,definition})
    if (context !== rootContext()) return
    rootWriteIntent = null
    message.success('更新成功')
    chainFormVisible.value = false
    await loadChain()
  } catch (error: any) {
    if (context === rootContext()) message.error(error.message || '更新失败')
  } finally { rootSaving = false }
}

watch(rootContext, () => { ++rootGeneration; activationDeadline.value = ''; chainInfo.value = {}; chainFormVisible.value = false; rootWriteIntent = null })

const handleCancelChain = () => {
  chainFormVisible.value = false
}

const handleTrigger = async () => {
  if (!canTriggerChain.value) {
    message.warning(triggerDisabledReason.value || '当前 CHAIN 不可触发')
    return
  }
  triggering.value = true
  try {
    await triggerChain(chainId.value)
    message.success('已创建新的手动运行')
    loadChain()
  } catch (error: any) {
    message.error(error.message || '触发失败')
  } finally {
    triggering.value = false
  }
}

const setChainEnabled = async (enabled: boolean) => {
  if (!canUpdateChain.value || rootSaving) return
  const context = rootContext(), target = rootId.value
  rootSaving = true
  try {
    const detail = await getChain(target)
    if (context !== rootContext() || target !== rootId.value) return
    const {revision,code,name,description,cronExpression,cronTimezone,fixedRateSeconds,executionStrategy,misfireStrategy,failureScheduleStrategy,chainParams,parameterStrategy,batchDateOffset} = detail
    const definition = {code,name,description,enabled,cronExpression:cronExpression || null,cronTimezone,fixedRateSeconds,executionStrategy,misfireStrategy,failureScheduleStrategy,chainParams,parameterStrategy,batchDateOffset,executionAuthorityUntil:enabled && (cronExpression || fixedRateSeconds) ? deadlineInstant(activationDeadline.value) : null}
    if (enabled && (definition.cronExpression || fixedRateSeconds) && !rootAction('activate')) {message.warning('缺少独立激活权限');return}
    const key = JSON.stringify([context,target,revision,definition])
    if (rootWriteIntent?.key !== key) rootWriteIntent = {key,commandId:crypto.randomUUID()}
    await updateChain(target, {commandId:rootWriteIntent.commandId,expectedRevision:revision,definition})
    if (context !== rootContext()) return
    rootWriteIntent = null
    message.success(enabled ? '已启用 CHAIN 调度' : '已禁用 CHAIN 调度')
    await loadChain()
  } catch (error:any) { if (context === rootContext()) message.error(error.message || '更新调度定义失败') }
  finally { rootSaving = false }
}
const handlePause = () => setChainEnabled(false)
const handleResume = () => setChainEnabled(true)

const CHAIN_LIST_PATH = isPlatformRuntimePath(route.path, 'scheduling')
  ? '/platform/scheduling/chain'
  : '/scheduling/chain'
const buildChainListQuery = () =>
  isPlatformRuntimePath(route.path, 'scheduling')
    ? buildPlatformSchedulingQuery({})
    : withActiveTenantQuery({}, resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId())

onMounted(() => {
  const id = chainId.value
  if (!/^[1-9][0-9]{0,18}$/.test(id)) {
    message.warning(
      '请先选择 CHAIN：从 CHAIN 列表中点击「详情」进入，或使用链接带参数 ?id=xxx 或 ?chainId=xxx',
    )
    router.replace({
      path: CHAIN_LIST_PATH,
      query: buildChainListQuery(),
    })
    return
  }
  loadChain()
})
</script>

<style scoped>
.chain-detail-container.chain-workspace{padding:0;height:100%;display:flex;flex-direction:column;min-height:0;position:relative}
.workspace-close{position:absolute;top:0;right:0;z-index:20;width:32px;height:32px;margin:0;padding:0;font-size:24px;line-height:1;background:#fff;border:0;border-radius:0;box-shadow:none}
.chain-workspace :deep(.ant-tabs-nav){display:none}
.chain-workspace :deep(.ant-tabs),.chain-workspace :deep(.ant-tabs-content-holder),.chain-workspace :deep(.ant-tabs-content),.chain-workspace :deep(.ant-tabs-tabpane){flex:1;min-height:0;height:100%}
.chain-workspace :deep(.chain-editor){height:100%;min-height:0}
.chain-detail-container {
  padding: 16px;
}

.info-card {
  margin-bottom: 16px;
}

:deep(.ant-table-thead > tr > th),
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>
